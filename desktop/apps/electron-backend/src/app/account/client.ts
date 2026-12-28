import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { AccountKeyBundle } from './crypto';
import { AccountHttp, fetchTransport } from './http';

export const API_BASE = 'https://yaiplayer-api.yai-media-player.workers.dev';

const packageVersion = (() => {
    try {
        const raw = readFileSync(
            join(__dirname, '../../../../package.json'),
            'utf8'
        );
        return JSON.parse(raw).version as string;
    } catch {
        return '0.2.0';
    }
})();

export function clientHeader(version = packageVersion): string {
    return `yai/desktop/${version}`;
}

export function desktopDevice(platform = process.platform): {
    name: string;
    kind: 'web';
} {
    return {
        name:
            platform === 'darwin'
                ? 'YAiPlayer Desktop (Mac)'
                : 'YAiPlayer Desktop (Windows)',
        kind: 'web',
    };
}

export class AccountApiError extends Error {
    constructor(
        readonly status: number,
        readonly code: string,
        message: string
    ) {
        super(message);
        this.name = 'AccountApiError';
    }
}

export interface AccountProfile {
    id: string;
    name: string;
    isMain: boolean;
    /** Sees the main profile's sources (site: «Видит плейлисты главного профиля»). */
    shareSources?: boolean;
    rev: number;
    updatedAt: number;
    deleted: boolean;
}

export interface AccountRecord {
    id: string;
    profileId: string;
    kind: string;
    data: Record<string, unknown>;
    secret: string | null;
    rev: number;
    updatedAt: number;
    deleted: boolean;
}

export interface SyncChange {
    id: string;
    profileId: string;
    kind: string;
    data?: Record<string, unknown>;
    secret?: string;
    baseRev: number;
    deleted?: boolean;
}

export class AccountApi {
    constructor(
        private readonly http: AccountHttp,
        private readonly base = API_BASE,
        private readonly device = desktopDevice(),
        private readonly header = clientHeader()
    ) {}

    health() {
        return this.call<{ ok: boolean; version?: string }>('GET', '/v1/health', undefined);
    }

    register(body: {
        login: string;
        password: string;
        recoveryCode: string;
        keys: AccountKeyBundle;
        profileName?: string;
    }) {
        return this.call<{
            token: string;
            account: { id: string; login: string };
            profileId: string;
        }>('POST', '/v1/auth/register', { ...body, device: this.device });
    }

    login(login: string, password: string) {
        return this.call<{
            token: string;
            account: { id: string; login: string };
            keys: AccountKeyBundle;
        }>('POST', '/v1/auth/login', { login, password, device: this.device });
    }

    recover(body: { login: string; recoveryCode: string; newPassword: string }) {
        return this.call<{
            token: string;
            account: { id: string; login: string };
            keys: AccountKeyBundle;
        }>('POST', '/v1/auth/recover', { ...body, device: this.device });
    }

    putKeys(
        token: string,
        keys: { keySalt: string; wrappedByPassword: string }
    ) {
        return this.call<Record<string, never>>('PUT', '/v1/keys', keys, token);
    }

    logout(token: string) {
        return this.call<Record<string, never>>('POST', '/v1/auth/logout', {}, token);
    }

    keys(token: string) {
        return this.call<AccountKeyBundle>('GET', '/v1/keys', undefined, token);
    }

    profiles(token: string) {
        return this.call<AccountProfile[]>('GET', '/v1/profiles', undefined, token);
    }

    createProfile(token: string, name: string, shareSources = false) {
        return this.call<AccountProfile>(
            'POST',
            '/v1/profiles',
            { name, shareSources },
            token
        );
    }

    patchProfile(
        token: string,
        id: string,
        patch: { name?: string; shareSources?: boolean } | string
    ) {
        return this.call<AccountProfile>(
            'PATCH',
            `/v1/profiles/${encodeURIComponent(id)}`,
            typeof patch === 'string' ? { name: patch } : patch,
            token
        );
    }

    deleteProfile(token: string, id: string) {
        return this.call<Record<string, never>>(
            'DELETE',
            `/v1/profiles/${encodeURIComponent(id)}`,
            undefined,
            token
        );
    }

    getSync(token: string, cursor: number) {
        return this.call<{
            profiles: AccountProfile[];
            records: AccountRecord[];
            cursor: number;
            more: boolean;
        }>(
            'GET',
            `/v1/sync?cursor=${cursor}&limit=500`,
            undefined,
            token
        );
    }

    postSync(token: string, changes: SyncChange[]) {
        return this.call<{
            applied: { id: string; rev: number }[];
            conflicts: { id: string; server: AccountRecord | null }[];
        }>('POST', '/v1/sync', { changes }, token);
    }

    pairStart(devicePub: string) {
        return this.call<{
            code: string;
            pollToken: string;
            expiresIn: number;
            url: string;
        }>('POST', '/v1/pair/start', { device: this.device, devicePub });
    }

    pairPoll(pollToken: string) {
        return this.call<{
            status: 'waiting' | 'expired' | 'ok';
            token?: string;
            profileId?: string | null;
            account?: { id: string; login: string };
            keys?: AccountKeyBundle & { wrappedForDevice?: string | null };
        }>('POST', '/v1/pair/poll', { pollToken });
    }

    pairInfo(token: string, code: string) {
        return this.call<{
            code: string;
            deviceName: string;
            deviceKind: string;
            devicePub: string | null;
        }>('GET', `/v1/pair/${encodeURIComponent(code)}`, undefined, token);
    }

    pairConfirm(
        token: string,
        body: { code: string; profileId?: string; wrappedForDevice?: string }
    ) {
        return this.call<Record<string, never>>(
            'POST',
            '/v1/pair/confirm',
            body,
            token
        );
    }

    private async call<T>(
        method: string,
        path: string,
        body: unknown,
        token?: string
    ): Promise<T> {
        const response = await this.http.request(path, {
            method,
            base: this.base.endsWith('/') ? this.base : `${this.base}/`,
            body,
            headers: {
                'X-YAi-Client': this.header,
                ...(token ? { authorization: `Bearer ${token}` } : {}),
            },
        });
        let parsed: any = {};
        if (response.body) {
            try {
                parsed = JSON.parse(response.body);
            } catch {
                parsed = {};
            }
        }
        if (response.status >= 400) {
            throw new AccountApiError(
                response.status,
                parsed?.error?.code || 'server_error',
                parsed?.error?.message || `HTTP ${response.status}`
            );
        }
        return parsed as T;
    }
}

export function createAccountApi(base = API_BASE, platform = process.platform): AccountApi {
    return new AccountApi(
        new AccountHttp(fetchTransport()),
        base,
        desktopDevice(platform),
        clientHeader()
    );
}
