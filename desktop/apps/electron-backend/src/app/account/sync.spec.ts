import { AccountApi, AccountRecord, SyncChange } from './client';
import { decryptSecret, encryptSecret } from './crypto';
import { emptySession, SessionData } from './session';
import { runSync } from './sync';

function server() {
    const records: AccountRecord[] = [];
    let rev = 2;
    const profiles = [
        {
            id: 'profmain1',
            name: 'Default',
            isMain: true,
            rev: 1,
            updatedAt: 1,
            deleted: false,
        },
    ];
    const api = {
        async profiles() {
            return profiles;
        },
        async getSync(_token: string, cursor: number) {
            return {
                profiles: profiles.filter((profile) => profile.rev > cursor),
                records: records.filter((record) => record.rev > cursor),
                cursor: rev,
                more: false,
            };
        },
        async postSync(_token: string, changes: SyncChange[]) {
            const applied: { id: string; rev: number }[] = [];
            const conflicts: { id: string; server: AccountRecord | null }[] = [];
            for (const change of changes) {
                const current = records.find((record) => record.id === change.id);
                if (current && current.rev !== change.baseRev) {
                    conflicts.push({ id: change.id, server: current });
                    continue;
                }
                if (!current && change.baseRev !== 0) {
                    conflicts.push({ id: change.id, server: null });
                    continue;
                }
                rev += 1;
                const row: AccountRecord = {
                    id: change.id,
                    profileId: change.profileId,
                    kind: change.kind,
                    data: change.deleted ? {} : (change.data ?? {}),
                    secret: change.deleted ? null : (change.secret ?? null),
                    rev,
                    updatedAt: Date.now(),
                    deleted: !!change.deleted,
                };
                if (current) Object.assign(current, row);
                else records.push(row);
                applied.push({ id: change.id, rev });
            }
            return { applied, conflicts };
        },
        async createProfile() {
            throw new Error('not used');
        },
    };
    return { api: api as unknown as AccountApi, records, get rev() { return rev; } };
}

describe('account sync', () => {
    jest.setTimeout(60_000);

    it('sends a stalker password encrypted and the other client reads it back', async () => {
        const cloud = server();
        const key = globalThis.crypto.getRandomValues(new Uint8Array(32));
        const first = emptySession();
        first.mainProfileId = 'profmain1';
        const pushed = await runSync(
            first,
            {
                sources: [
                    {
                        localId: 'local-1',
                        type: 'stalker',
                        name: 'Portal',
                        url: 'http://portal.example/c/',
                        mac: '00:1A:79:00:00:01',
                        password: 'portal-secret',
                        updatedAt: 1_000,
                    },
                ],
                favorites: [],
                profiles: [{ localId: 'default', name: 'Default', isMain: true }],
                profilesReady: false,
            },
            cloud.api,
            'token',
            key
        );
        expect(pushed.ops.map((op) => op.op)).toEqual(['ensure-profile']);
        expect(cloud.records).toHaveLength(1);
        expect(cloud.records[0].data).toMatchObject({ type: 'stalker', url: 'http://portal.example/c/' });
        expect(JSON.stringify(cloud.records[0])).not.toContain('portal-secret');
        await expect(decryptSecret(key, cloud.records[0].secret!)).resolves.toMatchObject({
            password: 'portal-secret',
        });

        const second = emptySession();
        const pulled = await runSync(
            second,
            {
                sources: [],
                favorites: [],
                profiles: [{ localId: 'default', name: 'Default', isMain: true }],
                profilesReady: false,
            },
            cloud.api,
            'token',
            key
        );
        const source = pulled.ops.find((op) => op.op === 'upsert-source');
        expect(source && source.op === 'upsert-source' && source.source.password).toBe('portal-secret');
    });

    it('keeps the newer source when both sides changed', async () => {
        const cloud = server();
        const key = globalThis.crypto.getRandomValues(new Uint8Array(32));
        const secret = await encryptSecret(key, { password: 'old' });
        cloud.records.push({
            id: '11111111-1111-4111-8111-111111111111',
            profileId: 'profmain1',
            kind: 'source',
            data: { type: 'stalker', name: 'Old', url: 'http://portal.example/c/' },
            secret,
            rev: 2,
            updatedAt: 5_000,
            deleted: false,
        });
        const state = emptySession();
        state.mainProfileId = 'profmain1';
        state.cursor = 0;
        state.sourceLinks = [
            {
                recordId: '11111111-1111-4111-8111-111111111111',
                localId: 'local-1',
                fingerprint: 'stale',
                rev: 1,
                updatedAt: 1,
            },
        ];
        const newerLocal = await runSync(
            state,
            {
                sources: [
                    {
                        localId: 'local-1',
                        type: 'stalker',
                        name: 'New name',
                        url: 'http://portal.example/c/',
                        password: 'old',
                        updatedAt: 9_000,
                    },
                ],
                favorites: [],
                profiles: [],
                profilesReady: false,
            },
            cloud.api,
            'token',
            key
        );
        expect(newerLocal.ops.find((op) => op.op === 'upsert-source')).toBeUndefined();
        expect(cloud.records[0].data).toMatchObject({ name: 'New name' });
        expect(cloud.records[0].rev).toBeGreaterThan(2);
    });

    it('does not upload a shorter favorite list while a channel is still pending', async () => {
        const cloud = server();
        const key = globalThis.crypto.getRandomValues(new Uint8Array(32));
        const state: SessionData = emptySession();
        state.mainProfileId = 'profmain1';
        state.cursor = 1;
        state.sourceLinks = [
            {
                recordId: '22222222-2222-4222-8222-222222222222',
                localId: 'local-1',
                fingerprint: 'x',
                rev: 2,
                updatedAt: 1,
            },
        ];
        const agreed = [
            { t: 'LIVE' as const, rid: '1', name: 'One', at: 2 },
            { t: 'LIVE' as const, rid: '2', name: 'Two', at: 1 },
        ];
        const { favoriteFingerprint, favoriteItemKey, favoriteRecordId } = await import('./records');
        const id = favoriteRecordId('profmain1', '22222222-2222-4222-8222-222222222222');
        state.favoriteStates = [
            {
                id,
                rev: 3,
                localFp: favoriteFingerprint(agreed),
                keys: agreed.map((item) => favoriteItemKey(item)),
                items: agreed,
            },
        ];
        const posted: SyncChange[] = [];
        const original = cloud.api.postSync.bind(cloud.api);
        cloud.api.postSync = async (token, changes) => {
            posted.push(...changes);
            return original(token, changes);
        };
        await runSync(
            state,
            {
                sources: [
                    {
                        localId: 'local-1',
                        type: 'm3u',
                        name: 'List',
                        url: 'https://example.test/list.m3u',
                        updatedAt: 1,
                    },
                ],
                favorites: [
                    {
                        localSourceId: 'local-1',
                        profileLocalId: 'default',
                        catalogLoaded: true,
                        unresolvedKeys: [favoriteItemKey(agreed[1])],
                        items: [agreed[0]],
                    },
                ],
                profiles: [],
                profilesReady: false,
            },
            cloud.api,
            'token',
            key
        );
        expect(posted.some((change) => change.kind === 'favorite')).toBe(false);
    });
});
