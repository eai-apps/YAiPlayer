import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { dirname } from 'node:path';
import { b64u, unb64u } from './crypto';

/** Encrypts small secrets. `null` means the secret must stay in memory only. */
export interface SecretBox {
    encrypt(plain: string): Promise<string | null>;
    decrypt(stored: string): Promise<string | null>;
}

export function memorySecretBox(): SecretBox {
    const kept = new Map<string, string>();
    let n = 0;
    return {
        async encrypt(plain) {
            const id = `m${++n}`;
            kept.set(id, plain);
            return id;
        },
        async decrypt(stored) {
            return kept.get(stored) ?? null;
        },
    };
}

/**
 * Electron safeStorage. Loaded with a dynamic require so unit tests that
 * never call this function do not start Electron.
 */
export function electronSecretBox(): SecretBox {
    return {
        async encrypt(plain) {
            const { safeStorage } = require('electron') as typeof import('electron');
            if (!safeStorage.isEncryptionAvailable()) return null;
            return safeStorage.encryptString(plain).toString('base64');
        },
        async decrypt(stored) {
            const { safeStorage } = require('electron') as typeof import('electron');
            if (!safeStorage.isEncryptionAvailable()) return null;
            return safeStorage.decryptString(Buffer.from(stored, 'base64'));
        },
    };
}

export interface SourceLink {
    recordId: string;
    localId: string;
    fingerprint: string;
    rev: number;
    updatedAt: number;
    /** Account profile that owns the record. Never changed by a sync, only by an explicit move. */
    profileId?: string;
    /**
     * Just written from the account: the first local fingerprint (after the
     * app normalised the row, e.g. a probed portal address) is adopted instead
     * of being pushed back as a change.
     */
    fresh?: boolean;
}

export interface PendingSource {
    fingerprint: string;
    rev: number;
    updatedAt: number;
    profileId: string;
}

export interface SyncReport {
    at: number;
    ok: boolean;
    error?: string;
    pulledSources: number;
    pulledFavorites: number;
    skippedSources: number;
    pushed: number;
}

export interface FavoriteState {
    id: string;
    rev: number;
    localFp: string;
    keys: string[];
    /** Last agreed items, so an unloaded channel is not dropped on the next push. */
    items: unknown[];
    /** Account profile and source record the favorites list belongs to. */
    profileId?: string;
    sourceRid?: string;
}

export interface ProfileLink {
    serverId: string;
    localId: string;
    name: string;
    isMain: boolean;
    /** Also shows the main profile's sources. */
    shareSources?: boolean;
}

/** Per source record: the site's settings and what was last reported. */
export interface SourceReportState {
    settings?: { rev: number; data: Record<string, unknown> };
    status?: { rev: number; data: Record<string, unknown> };
    /** What this computer sent last, without the time. */
    sent?: string;
}

export interface SessionData {
    tokenEnc?: string;
    dataKeyEnc?: string;
    devicePkcs8Enc?: string;
    accountId?: string;
    login?: string;
    mainProfileId?: string;
    /** Wrapped key material. Not the data key. */
    keys?: {
        keySalt?: string | null;
        wrappedByPassword?: string | null;
        wrappedByRecovery?: string | null;
    };
    cursor: number;
    sourceLinks: SourceLink[];
    favoriteStates: FavoriteState[];
    profileLinks: ProfileLink[];
    /** Per sub-profile: the source records chosen for it (SYNC_API §16). Absent profile = no choice. */
    profilePicks?: Record<string, string[]>;
    /** Source status and settings records (SYNC_API §17) by source record id. */
    sourceReports?: Record<string, SourceReportState>;
    /** Account profile whose sources this computer shows. Main when unset. */
    activeProfileId?: string;
    /** Records handed to the app for creation, waiting for its local id (ack). */
    pendingSources?: Record<string, PendingSource>;
    /**
     * Per source record: the profile whose favorites this computer shows and
     * edits. The TV keeps favorites per viewing profile, often not the
     * source's owner; the list shown here is the one written back.
     */
    favoriteProfileBySource?: Record<string, string>;
    lastSync?: SyncReport;
    pair?: { pollTokenEnc?: string; code: string; url: string; expiresAt: number };
}

export function emptySession(): SessionData {
    return {
        cursor: 0,
        sourceLinks: [],
        favoriteStates: [],
        profileLinks: [],
    };
}

export class SessionStore {
    private data: SessionData = emptySession();
    private loaded = false;
    /** Secrets that could not be written because encryption is unavailable. */
    readonly memory = {
        token: undefined as string | undefined,
        dataKey: undefined as Uint8Array | undefined,
        devicePkcs8: undefined as Uint8Array | undefined,
        pollToken: undefined as string | undefined,
    };

    constructor(
        private readonly box: SecretBox,
        private readonly file: {
            read: () => Promise<string | null>;
            write: (text: string) => Promise<void>;
        }
    ) {}

    async load(): Promise<void> {
        if (this.loaded) return;
        this.loaded = true;
        const raw = await this.file.read();
        if (!raw) return;
        try {
            const parsed = JSON.parse(raw) as SessionData;
            this.data = { ...emptySession(), ...parsed };
        } catch {
            this.data = emptySession();
        }
    }

    snapshot(): SessionData {
        return this.data;
    }

    async token(): Promise<string | undefined> {
        if (this.memory.token) return this.memory.token;
        if (!this.data.tokenEnc) return undefined;
        const plain = await this.box.decrypt(this.data.tokenEnc);
        if (plain) this.memory.token = plain;
        return plain ?? undefined;
    }

    async dataKey(): Promise<Uint8Array | undefined> {
        if (this.memory.dataKey) return this.memory.dataKey;
        if (!this.data.dataKeyEnc) return undefined;
        const plain = await this.box.decrypt(this.data.dataKeyEnc);
        if (!plain) return undefined;
        const key = unb64u(plain);
        this.memory.dataKey = key;
        return key;
    }

    async devicePkcs8(): Promise<Uint8Array | undefined> {
        if (this.memory.devicePkcs8) return this.memory.devicePkcs8;
        if (!this.data.devicePkcs8Enc) return undefined;
        const plain = await this.box.decrypt(this.data.devicePkcs8Enc);
        if (!plain) return undefined;
        const key = unb64u(plain);
        this.memory.devicePkcs8 = key;
        return key;
    }

    async pollToken(): Promise<string | undefined> {
        if (this.memory.pollToken) return this.memory.pollToken;
        if (!this.data.pair?.pollTokenEnc) return undefined;
        const plain = await this.box.decrypt(this.data.pair.pollTokenEnc);
        if (plain) this.memory.pollToken = plain;
        return plain ?? undefined;
    }

    async update(patch: Partial<SessionData> & {
        token?: string | null;
        dataKey?: Uint8Array | null;
        devicePkcs8?: Uint8Array | null;
        pollToken?: string | null;
    }): Promise<void> {
        await this.load();
        const next: SessionData = { ...this.data, ...patch };
        if ('token' in patch) {
            if (!patch.token) {
                delete next.tokenEnc;
                this.memory.token = undefined;
            } else {
                const enc = await this.box.encrypt(patch.token);
                if (enc) {
                    next.tokenEnc = enc;
                    this.memory.token = undefined;
                } else {
                    delete next.tokenEnc;
                    this.memory.token = patch.token;
                }
            }
        }
        if ('dataKey' in patch) {
            if (!patch.dataKey) {
                delete next.dataKeyEnc;
                this.memory.dataKey = undefined;
            } else {
                const enc = await this.box.encrypt(b64u(patch.dataKey));
                if (enc) {
                    next.dataKeyEnc = enc;
                    this.memory.dataKey = undefined;
                } else {
                    delete next.dataKeyEnc;
                    this.memory.dataKey = patch.dataKey;
                }
            }
        }
        if ('devicePkcs8' in patch) {
            if (!patch.devicePkcs8) {
                delete next.devicePkcs8Enc;
                this.memory.devicePkcs8 = undefined;
            } else {
                const enc = await this.box.encrypt(b64u(patch.devicePkcs8));
                if (enc) {
                    next.devicePkcs8Enc = enc;
                    this.memory.devicePkcs8 = undefined;
                } else {
                    delete next.devicePkcs8Enc;
                    this.memory.devicePkcs8 = patch.devicePkcs8;
                }
            }
        }
        if ('pollToken' in patch) {
            next.pair = next.pair ? { ...next.pair } : undefined;
            if (!patch.pollToken) {
                this.memory.pollToken = undefined;
                if (next.pair) delete next.pair.pollTokenEnc;
            } else if (next.pair) {
                const enc = await this.box.encrypt(patch.pollToken);
                if (enc) {
                    next.pair.pollTokenEnc = enc;
                    this.memory.pollToken = undefined;
                } else {
                    delete next.pair.pollTokenEnc;
                    this.memory.pollToken = patch.pollToken;
                }
            }
        }
        delete (next as { token?: unknown }).token;
        delete (next as { dataKey?: unknown }).dataKey;
        delete (next as { devicePkcs8?: unknown }).devicePkcs8;
        delete (next as { pollToken?: unknown }).pollToken;
        this.data = next;
        await this.file.write(JSON.stringify(next));
    }

    async clearAccount(): Promise<void> {
        this.memory.token = undefined;
        this.memory.dataKey = undefined;
        this.memory.devicePkcs8 = undefined;
        this.memory.pollToken = undefined;
        this.data = emptySession();
        await this.file.write(JSON.stringify(this.data));
    }
}

export function fileSessionPort(path: string): {
    read: () => Promise<string | null>;
    write: (text: string) => Promise<void>;
} {
    return {
        async read() {
            try {
                return await readFile(path, 'utf8');
            } catch {
                return null;
            }
        },
        async write(text: string) {
            await mkdir(dirname(path), { recursive: true });
            await writeFile(path, text, 'utf8');
        },
    };
}
