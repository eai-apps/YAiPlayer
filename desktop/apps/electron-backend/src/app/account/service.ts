import { AccountKeyBundle, exportPrivatePkcs8, exportPublicRaw, importPrivatePkcs8, newAccountKeys, newDeviceKeyPair, newRecoveryCode, unlockWithPassword, unlockWithRecovery, unwrapOnDevice, wrapByPassword, wrapForDevice } from './crypto';
import { AccountApi, AccountApiError } from './client';
import { SyncSnapshot, runSync } from './sync';
import { SessionStore } from './session';

export interface AccountStatus {
    phase: 'signedOut' | 'signedIn' | 'locked' | 'pairing';
    login?: string;
    accountId?: string;
    /** Present only on the register response. Never written to disk. */
    recoveryCode?: string;
    pair?: { code: string; url: string; qrDataUrl: string; expiresAt: number };
    error?: { code: string };
    storage: 'safe' | 'memory';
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
        private readonly now: () => number = () => Date.now()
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
        return {
            phase: key ? 'signedIn' : 'locked',
            login: data.login,
            accountId: data.accountId,
            storage,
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
                favoriteStates: [],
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
                favoriteStates: [],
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
                favoriteStates: [],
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
                favoriteStates: [],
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
        try {
            const state = this.store.snapshot();
            const result = await runSync(state, snapshot, this.api, token, dataKey);
            await this.store.update(state);
            return result;
        } catch (error) {
            return { error: { code: errorCode(error) }, ops: [] };
        }
    }

    async ack(body: AckBody): Promise<AccountStatus> {
        const state = this.store.snapshot();
        if (typeof body.cursor === 'number') state.cursor = body.cursor;
        for (const link of body.sourceLinks ?? []) {
            const existing = state.sourceLinks.find((item) => item.recordId === link.recordId);
            if (existing) existing.localId = link.localId;
            else {
                state.sourceLinks.push({
                    recordId: link.recordId,
                    localId: link.localId,
                    fingerprint: '',
                    rev: 0,
                    updatedAt: 0,
                });
            }
        }
        for (const link of body.profileLinks ?? []) {
            const existing = state.profileLinks.find((item) => item.serverId === link.serverId);
            if (existing) existing.localId = link.localId;
        }
        await this.store.update(state);
        return this.status();
    }
}

export type { AccountKeyBundle };
