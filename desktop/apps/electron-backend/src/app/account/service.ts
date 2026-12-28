import { ReportInput, ReportPorts, reportSource } from './source-reports';
import { AccountKeyBundle, exportPrivatePkcs8, exportPublicRaw, importPrivatePkcs8, newAccountKeys, newDeviceKeyPair, newRecoveryCode, unlockWithPassword, unlockWithRecovery, unwrapOnDevice, wrapByPassword, wrapForDevice } from './crypto';
import { AccountApi, AccountApiError } from './client';
import { SyncLog, SyncSnapshot, runSync } from './sync';
import { SessionStore, SyncReport } from './session';

export interface AccountProfileView {
    id: string;
    name: string;
    isMain: boolean;
    shareSources: boolean;
    sharedSources?: string[];
}

export interface AccountStatus {
    phase: 'signedOut' | 'signedIn' | 'locked' | 'pairing';
    login?: string;
    accountId?: string;
    /** Present only on the register response. Never written to disk. */
    recoveryCode?: string;
    pair?: { code: string; url: string; qrDataUrl: string; expiresAt: number };
    error?: { code: string };
    storage: 'safe' | 'memory';
    /** Signed in only: the account's profiles, main first. */
    profiles?: AccountProfileView[];
    /** Profile whose sources this computer shows. */
    activeProfileId?: string;
    /** Local source id → owning profile id. */
    sourceProfiles?: Record<string, string>;
    /** Local source id → refresh settings chosen on the site (§17). */
    sourceSettings?: Record<
        string,
        { rev: number; playlistRefresh?: unknown; epgRefresh?: unknown }
    >;
    lastSync?: SyncReport;
}

export interface AckBody {
    cursor?: number;
    sourceLinks?: { recordId: string; localId: string }[];
    profileLinks?: { serverId: string; localId: string }[];
}

function errorCode(error: unknown): string {
    if (error instanceof AccountApiError) return error.code;
    if (error instanceof Error && error.message === 'no_main_profile') return 'no_main_profile';
    return 'network';
}

export class AccountService {
    private recoveryOnce?: string;

    constructor(
        private readonly api: AccountApi,
        private readonly store: SessionStore,
        private readonly qr: (text: string) => Promise<string> = async (text) => text,
        private readonly now: () => number = () => Date.now(),
        private readonly log: SyncLog = () => undefined
    ) {}

    async status(): Promise<AccountStatus> {
        await this.store.load();
        const token = await this.store.token();
        const data = this.store.snapshot();
        const storage: AccountStatus['storage'] = this.store.memory.token ? 'memory' : 'safe';
        if (data.pair && data.pair.expiresAt > this.now() && !token) {
            return {
                phase: 'pairing',
                pair: {
                    code: data.pair.code,
                    url: data.pair.url,
                    qrDataUrl: await this.qr(data.pair.url),
                    expiresAt: data.pair.expiresAt,
                },
                storage,
            };
        }
        if (!token) return { phase: 'signedOut', storage };
        const key = await this.store.dataKey();
        const main = data.profileLinks.find((link) => link.isMain);
        const profiles: AccountProfileView[] = [...data.profileLinks]
            .sort((a, b) => Number(b.isMain) - Number(a.isMain))
            .map((link) => ({
                id: link.serverId,
                name: link.name,
                isMain: link.isMain,
                shareSources: !link.isMain && !!link.shareSources,
                sharedSources:
                    !link.isMain && data.profilePicks?.[link.serverId]
                        ? data.sourceLinks
                              .filter((s) => data.profilePicks?.[link.serverId]?.includes(s.recordId))
                              .map((s) => s.localId)
                        : undefined,
            }));
        const sourceSettings: NonNullable<AccountStatus['sourceSettings']> = {};
        for (const link of data.sourceLinks) {
            const site = data.sourceReports?.[link.recordId]?.settings;
            if (!site) continue;
            sourceSettings[link.localId] = {
                rev: site.rev,
                playlistRefresh: site.data['playlistRefresh'],
                epgRefresh: site.data['epgRefresh'],
            };
        }
        const sourceProfiles: Record<string, string> = {};
        for (const link of data.sourceLinks) {
            const owner = link.profileId ?? main?.serverId;
            if (owner) sourceProfiles[link.localId] = owner;
        }
        return {
            phase: key ? 'signedIn' : 'locked',
            login: data.login,
            accountId: data.accountId,
            storage,
            profiles,
            activeProfileId: data.activeProfileId ?? main?.serverId,
            sourceProfiles,
            sourceSettings,
            lastSync: data.lastSync,
        };
    }

    async register(login: string, password: string): Promise<AccountStatus> {
        try {
            const recoveryCode = newRecoveryCode();
            const made = await newAccountKeys(password, recoveryCode);
            const result = await this.api.register({
                login: login.trim().toLowerCase(),
                password,
                recoveryCode,
                keys: made.keys,
                profileName: 'Default',
            });
            await this.store.update({
                token: result.token,
                dataKey: made.dataKey,
                accountId: result.account.id,
                login: result.account.login,
                mainProfileId: result.profileId,
                keys: made.keys,
                profileLinks: [
                    {
                        serverId: result.profileId,
                        localId: 'default',
                        name: 'Default',
                        isMain: true,
                    },
                ],
                cursor: 0,
                sourceLinks: [],
                profilePicks: undefined,
                sourceReports: undefined,
                favoriteStates: [],
                activeProfileId: undefined,
                pendingSources: {},
                lastSync: undefined,
                pair: undefined,
                devicePkcs8: null,
                pollToken: null,
            });
            return { ...(await this.status()), recoveryCode };
        } catch (error) {
            return { ...(await this.status()), error: { code: errorCode(error) } };
        }
    }

    async login(login: string, password: string): Promise<AccountStatus> {
        try {
            const result = await this.api.login(login.trim().toLowerCase(), password);
            let dataKey: Uint8Array | undefined;
            try {
                dataKey = await unlockWithPassword(result.keys, password);
            } catch {
                dataKey = undefined;
            }
            await this.store.update({
                token: result.token,
                dataKey: dataKey ?? null,
                accountId: result.account.id,
                login: result.account.login,
                keys: result.keys,
                cursor: 0,
                sourceLinks: [],
                profilePicks: undefined,
                sourceReports: undefined,
                favoriteStates: [],
                activeProfileId: undefined,
                pendingSources: {},
                lastSync: undefined,
                profileLinks: [],
                pair: undefined,
                devicePkcs8: null,
            });
            return this.status();
        } catch (error) {
            return { ...(await this.status()), error: { code: errorCode(error) } };
        }
    }

    async recover(login: string, recoveryCode: string, newPassword: string): Promise<AccountStatus> {
        try {
            // Same order as the site: the server checks the code and sets a new
            // password, then the recovery wrap opens the existing data key and
            // PUT /v1/keys stores a fresh password wrap of that same key.
            const result = await this.api.recover({
                login: login.trim().toLowerCase(),
                recoveryCode,
                newPassword,
            });
            const dataKey = await unlockWithRecovery(result.keys, recoveryCode);
            const wrapped = await wrapByPassword(dataKey, newPassword);
            await this.api.putKeys(result.token, wrapped);
            await this.store.update({
                token: result.token,
                dataKey,
                accountId: result.account.id,
                login: result.account.login,
                keys: { ...result.keys, ...wrapped },
                cursor: 0,
                sourceLinks: [],
                profilePicks: undefined,
                sourceReports: undefined,
                favoriteStates: [],
                activeProfileId: undefined,
                pendingSources: {},
                lastSync: undefined,
                profileLinks: [],
            });
            return this.status();
        } catch (error) {
            return { ...(await this.status()), error: { code: errorCode(error) } };
        }
    }

    /** Unlocks an already signed-in session whose password wrap did not open. */
    async unlock(recoveryCode: string): Promise<AccountStatus> {
        try {
            const keys = this.store.snapshot().keys;
            const dataKey = await unlockWithRecovery(keys ?? {}, recoveryCode);
            await this.store.update({ dataKey });
            return this.status();
        } catch (error) {
            return { ...(await this.status()), error: { code: errorCode(error) } };
        }
    }

    /** Sends `source_status` for one linked source, if something changed. */
    async report(input: ReportInput, ports: ReportPorts) {
        await this.store.load();
        const token = await this.store.token();
        if (!token) return { result: 'unlinked' as const };
        const state = this.store.snapshot();
        try {
            const result = await reportSource(state, input, this.api, token, ports, this.now());
            if (result === 'sent' || result === 'conflict') {
                await this.store.update({ sourceReports: state.sourceReports });
                this.log(`source report ${result}`);
            }
            return { result };
        } catch (error) {
            this.log(`source report failed: ${errorCode(error)}`);
            return { error: { code: errorCode(error) } };
        }
    }

    async logout(): Promise<AccountStatus> {
        const token = await this.store.token();
        if (token) {
            try {
                await this.api.logout(token);
            } catch {
                /* the local session is cleared either way */
            }
        }
        await this.store.clearAccount();
        return this.status();
    }

    async pairStart(): Promise<AccountStatus> {
        try {
            const pair = await newDeviceKeyPair();
            const devicePub = await exportPublicRaw(pair.publicKey);
            const pkcs8 = await exportPrivatePkcs8(pair.privateKey);
            const started = await this.api.pairStart(devicePub);
            await this.store.update({
                devicePkcs8: pkcs8,
                pollToken: started.pollToken,
                pair: {
                    code: started.code,
                    url: started.url,
                    expiresAt: this.now() + started.expiresIn * 1000,
                },
            });
            return this.status();
        } catch (error) {
            return { ...(await this.status()), error: { code: errorCode(error) } };
        }
    }

    async pairPoll(): Promise<AccountStatus> {
        try {
            const pollToken = await this.store.pollToken();
            if (!pollToken) return { ...(await this.status()), error: { code: 'not_found' } };
            const polled = await this.api.pairPoll(pollToken);
            if (polled.status === 'waiting') return this.status();
            if (polled.status === 'expired' || !polled.token || !polled.account) {
                await this.store.update({ pair: undefined, devicePkcs8: null, pollToken: null });
                return { ...(await this.status()), error: { code: 'expired' } };
            }
            let dataKey: Uint8Array | undefined;
            const pkcs8 = await this.store.devicePkcs8();
            const wrapped = polled.keys?.wrappedForDevice;
            if (pkcs8 && wrapped) {
                const privateKey = await importPrivatePkcs8(pkcs8);
                dataKey = await unwrapOnDevice(privateKey, wrapped);
            }
            await this.store.update({
                token: polled.token,
                dataKey: dataKey ?? null,
                accountId: polled.account.id,
                login: polled.account.login,
                keys: polled.keys,
                mainProfileId: polled.profileId ?? undefined,
                cursor: 0,
                sourceLinks: [],
                profilePicks: undefined,
                sourceReports: undefined,
                favoriteStates: [],
                activeProfileId: undefined,
                pendingSources: {},
                lastSync: undefined,
                profileLinks: [],
                pair: undefined,
                devicePkcs8: null,
                pollToken: null,
            });
            return this.status();
        } catch (error) {
            return { ...(await this.status()), error: { code: errorCode(error) } };
        }
    }

    async pairCancel(): Promise<AccountStatus> {
        await this.store.update({ pair: undefined, devicePkcs8: null, pollToken: null });
        return this.status();
    }

    /** Signed-in device confirms a code shown on another screen. Used by the local test. */
    async confirmPair(code: string): Promise<AccountStatus> {
        try {
            const token = await this.store.token();
            const dataKey = await this.store.dataKey();
            if (!token || !dataKey) return { ...(await this.status()), error: { code: 'unauthorized' } };
            const info = await this.api.pairInfo(token, code);
            const wrappedForDevice = info.devicePub
                ? await wrapForDevice(dataKey, info.devicePub)
                : undefined;
            await this.api.pairConfirm(token, {
                code,
                profileId: this.store.snapshot().mainProfileId,
                wrappedForDevice,
            });
            return this.status();
        } catch (error) {
            return { ...(await this.status()), error: { code: errorCode(error) } };
        }
    }

    async sync(snapshot: SyncSnapshot) {
        await this.store.load();
        const token = await this.store.token();
        const dataKey = await this.store.dataKey();
        if (!token) return { error: { code: 'unauthorized' as const }, ops: [] };
        if (!dataKey) return { error: { code: 'locked' as const }, ops: [] };
        const state = this.store.snapshot();
        try {
            const result = await runSync(state, snapshot, this.api, token, dataKey, this.log);
            state.lastSync = {
                at: this.now(),
                ok: true,
                ...(result.stats ?? {
                    pulledSources: 0,
                    pulledFavorites: 0,
                    skippedSources: 0,
                    pushed: 0,
                }),
            };
            await this.store.update(state);
            return result;
        } catch (error) {
            const code = errorCode(error);
            this.log(`sync failed: ${code} ${error instanceof Error ? error.message.slice(0, 200) : ''}`);
            state.lastSync = {
                at: this.now(),
                ok: false,
                error: code,
                pulledSources: 0,
                pulledFavorites: 0,
                skippedSources: 0,
                pushed: 0,
            };
            await this.store.update(state);
            return { error: { code }, ops: [] };
        }
    }

    /** Shows this profile's sources on this computer. */
    async setActiveProfile(profileId: string): Promise<AccountStatus> {
        await this.store.load();
        const state = this.store.snapshot();
        if (state.profileLinks.some((link) => link.serverId === profileId)) {
            state.activeProfileId = profileId;
            await this.store.update(state);
        }
        return this.status();
    }

    /** Site: «Видит плейлисты главного профиля». */
    async setShareSources(profileId: string, share: boolean): Promise<AccountStatus> {
        await this.store.load();
        const token = await this.store.token();
        if (!token) return { ...(await this.status()), error: { code: 'unauthorized' } };
        const state = this.store.snapshot();
        const link = state.profileLinks.find((item) => item.serverId === profileId);
        if (!link || link.isMain) return { ...(await this.status()), error: { code: 'forbidden' } };
        try {
            const saved = await this.api.patchProfile(token, profileId, { shareSources: share });
            link.shareSources = !!saved.shareSources;
            await this.store.update(state);
            return this.status();
        } catch (error) {
            return { ...(await this.status()), error: { code: errorCode(error) } };
        }
    }

    async createProfile(name: string): Promise<AccountStatus> {
        await this.store.load();
        const token = await this.store.token();
        if (!token) return { ...(await this.status()), error: { code: 'unauthorized' } };
        const clean = name.trim().slice(0, 40);
        if (!clean) return { ...(await this.status()), error: { code: 'bad_request' } };
        try {
            const created = await this.api.createProfile(token, clean);
            const state = this.store.snapshot();
            state.profileLinks = [
                ...state.profileLinks.filter((link) => link.serverId !== created.id),
                {
                    serverId: created.id,
                    localId: `account:${created.id}`,
                    name: created.name,
                    isMain: false,
                    shareSources: !!created.shareSources,
                },
            ];
            state.activeProfileId = created.id;
            await this.store.update(state);
            return this.status();
        } catch (error) {
            return { ...(await this.status()), error: { code: errorCode(error) } };
        }
    }

    /**
     * Deletes a profile on the server. Its sources and favorites are marked
     * deleted there and leave every device on the next sync. Main cannot be deleted.
     */
    async deleteProfile(profileId: string): Promise<AccountStatus> {
        await this.store.load();
        const token = await this.store.token();
        if (!token) return { ...(await this.status()), error: { code: 'unauthorized' } };
        const state = this.store.snapshot();
        const link = state.profileLinks.find((item) => item.serverId === profileId);
        if (!link || link.isMain) {
            return { ...(await this.status()), error: { code: 'forbidden' } };
        }
        try {
            await this.api.deleteProfile(token, profileId);
            this.log(`profile ${profileId} deleted`);
            if (state.activeProfileId === profileId) state.activeProfileId = undefined;
            await this.store.update(state);
            return this.status();
        } catch (error) {
            return { ...(await this.status()), error: { code: errorCode(error) } };
        }
    }

    /** Moves one local source (its account record) to another profile on the next sync. */
    async moveSource(localId: string, profileId: string): Promise<AccountStatus> {
        await this.store.load();
        const state = this.store.snapshot();
        const link = state.sourceLinks.find((item) => item.localId === localId);
        if (!link || !state.profileLinks.some((item) => item.serverId === profileId)) {
            return { ...(await this.status()), error: { code: 'not_found' } };
        }
        if (link.profileId !== profileId) {
            link.profileId = profileId;
            link.fingerprint = '';
            link.fresh = false;
            this.log(`source ${link.recordId} moved to profile ${profileId}`);
            await this.store.update(state);
        }
        return this.status();
    }

    /** Next sync reads every record again. Nothing local is deleted. */
    async resetSync(): Promise<AccountStatus> {
        await this.store.load();
        const state = this.store.snapshot();
        state.cursor = 0;
        state.favoriteStates = [];
        this.log('full reload requested');
        await this.store.update(state);
        return this.status();
    }

    async ack(body: AckBody): Promise<AccountStatus> {
        const state = this.store.snapshot();
        if (typeof body.cursor === 'number') state.cursor = body.cursor;
        const pending = state.pendingSources ?? {};
        for (const link of body.sourceLinks ?? []) {
            const known = pending[link.recordId];
            delete pending[link.recordId];
            const existing = state.sourceLinks.find((item) => item.recordId === link.recordId);
            if (existing) {
                existing.localId = link.localId;
                existing.fresh = true;
                if (known) {
                    existing.rev = known.rev;
                    existing.profileId = known.profileId;
                }
            } else {
                // The server's revision and profile, so the next sync neither
                // pushes the record back nor moves it to another profile.
                state.sourceLinks.push({
                    recordId: link.recordId,
                    localId: link.localId,
                    fingerprint: known?.fingerprint ?? '',
                    rev: known?.rev ?? 0,
                    updatedAt: known?.updatedAt ?? 0,
                    profileId: known?.profileId,
                    fresh: true,
                });
            }
        }
        state.pendingSources = pending;
        for (const link of body.profileLinks ?? []) {
            const existing = state.profileLinks.find((item) => item.serverId === link.serverId);
            if (existing) existing.localId = link.localId;
        }
        await this.store.update(state);
        return this.status();
    }
}

export type { AccountKeyBundle };
