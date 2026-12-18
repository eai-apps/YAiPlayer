import { AccountApi, AccountRecord, SyncChange } from './client';
import { encryptSecret } from './crypto';
import { AccountService } from './service';
import { memorySecretBox, SessionStore } from './session';
import { LocalSource } from './records';

/** Server with a main profile and two more, like an account set up on the TV. */
function cloud() {
    let rev = 10;
    const profiles = [
        { id: 'profmain1', name: 'sly', isMain: true, rev: 1, updatedAt: 1, deleted: false },
        { id: 'profstalk', name: 'Сталкер', isMain: false, rev: 2, updatedAt: 1, deleted: false },
        { id: 'profshow1', name: 'ShowTime', isMain: false, rev: 3, updatedAt: 1, deleted: false },
    ];
    const records: AccountRecord[] = [];
    const pushes: SyncChange[][] = [];
    const deletedProfiles: string[] = [];
    const api = {
        async profiles() {
            return profiles;
        },
        async getSync(_token: string, cursor: number) {
            return {
                profiles: profiles.filter((p) => p.rev > cursor),
                records: records.filter((r) => r.rev > cursor),
                cursor: rev,
                more: false,
            };
        },
        async postSync(_token: string, changes: SyncChange[]) {
            pushes.push(changes);
            const applied: { id: string; rev: number }[] = [];
            const conflicts: { id: string; server: AccountRecord | null }[] = [];
            for (const change of changes) {
                const current = records.find((r) => r.id === change.id);
                if (current && current.rev !== change.baseRev) {
                    conflicts.push({ id: change.id, server: { ...current } });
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
                    updatedAt: 5000,
                    deleted: !!change.deleted,
                };
                if (current) Object.assign(current, row);
                else records.push(row);
                applied.push({ id: change.id, rev });
            }
            return { applied, conflicts };
        },
        async createProfile(_token: string, name: string) {
            rev += 1;
            const made = { id: `prof${rev}`, name, isMain: false, rev, updatedAt: 1, deleted: false };
            profiles.push(made);
            return made;
        },
        async deleteProfile(_token: string, id: string) {
            deletedProfiles.push(id);
            rev += 1;
            for (const record of records.filter((r) => r.profileId === id)) {
                Object.assign(record, { deleted: true, rev, data: {}, secret: null });
            }
            const p = profiles.find((item) => item.id === id);
            if (p) Object.assign(p, { deleted: true, rev });
            return {};
        },
    };
    return { api: api as unknown as AccountApi, records, pushes, deletedProfiles, bump: () => ++rev };
}

async function seed(server: ReturnType<typeof cloud>, key: Uint8Array) {
    const add = async (
        id: string,
        profileId: string,
        data: Record<string, string>,
        secret: Record<string, string>
    ) => {
        server.records.push({
            id,
            profileId,
            kind: 'source',
            data,
            secret: await encryptSecret(key, secret),
            rev: server.bump(),
            updatedAt: 1000,
            deleted: false,
        });
    };
    await add('rec-stalker', 'profstalk', { type: 'stalker', name: '11', url: 'http://portal.example:8080/c/' }, {
        mac: '00:1A:79:00:00:01',
        serial: 'ABCDEF1234567',
        deviceId: 'd1',
        username: 'u',
        password: 'p',
    });
    await add('rec-edem', 'profshow1', { type: 'm3u', name: 'Edem' }, { url: 'http://m3u.example/edem.m3u' });
    await add('rec-main', 'profmain1', { type: 'm3u', name: 'Мой плейлист 2' }, { url: 'http://m3u.example/my.m3u' });
}

async function signedIn(server: ReturnType<typeof cloud>, key: Uint8Array) {
    let file: string | null = null;
    const store = new SessionStore(memorySecretBox(), {
        read: async () => file,
        write: async (text) => {
            file = text;
        },
    });
    const account = new AccountService(server.api, store);
    await store.update({ token: 't', dataKey: key, login: 'sly', mainProfileId: 'profmain1', cursor: 0 });
    return account;
}

/** What the desktop renderer does with the ops: create rows, then ack. */
async function applyAll(account: AccountService, ops: { op: string; recordId?: string; localId?: string; source?: LocalSource }[], local: LocalSource[], result: { pendingCursor: number }) {
    const links: { recordId: string; localId: string }[] = [];
    for (const op of ops) {
        if (op.op === 'upsert-source' && op.source && op.recordId && !op.localId) {
            const localId = `local-${op.recordId}`;
            // The app normalises a portal address after probing it.
            const url = op.source.type === 'stalker' ? 'http://portal.example:8080/stalker_portal/server/load.php' : op.source.url;
            local.push({ ...op.source, url, localId, updatedAt: Date.now() + 10_000 });
            links.push({ recordId: op.recordId, localId });
        }
    }
    await account.ack({ cursor: result.pendingCursor, sourceLinks: links });
}

describe('account profiles on the desktop', () => {
    jest.setTimeout(60_000);

    it('never moves records of other profiles to main on the sync after sign-in', async () => {
        const server = cloud();
        const key = globalThis.crypto.getRandomValues(new Uint8Array(32));
        await seed(server, key);
        const account = await signedIn(server, key);
        const local: LocalSource[] = [];

        const first = await account.sync({ sources: [], favorites: [], profiles: [], profilesReady: false });
        expect('error' in first && first.error).toBeFalsy();
        expect(first.ops.filter((op) => op.op === 'upsert-source')).toHaveLength(3);
        await applyAll(account, first.ops as never, local, first as never);

        // Second and third syncs: nothing may be pushed back.
        await account.sync({ sources: local, favorites: [], profiles: [], profilesReady: false });
        await account.sync({ sources: local, favorites: [], profiles: [], profilesReady: false });
        expect(server.pushes.flat()).toEqual([]);
        expect(server.records.find((r) => r.id === 'rec-stalker')?.profileId).toBe('profstalk');
        expect(server.records.find((r) => r.id === 'rec-edem')?.profileId).toBe('profshow1');

        const status = await account.status();
        expect(status.profiles?.map((p) => p.name)).toEqual(['sly', 'Сталкер', 'ShowTime']);
        expect(status.sourceProfiles).toEqual({
            'local-rec-stalker': 'profstalk',
            'local-rec-edem': 'profshow1',
            'local-rec-main': 'profmain1',
        });
    });

    it('keeps the owner profile when the user edits a source on the desktop', async () => {
        const server = cloud();
        const key = globalThis.crypto.getRandomValues(new Uint8Array(32));
        await seed(server, key);
        const account = await signedIn(server, key);
        const local: LocalSource[] = [];
        const first = await account.sync({ sources: [], favorites: [], profiles: [], profilesReady: false });
        await applyAll(account, first.ops as never, local, first as never);
        await account.sync({ sources: local, favorites: [], profiles: [], profilesReady: false });

        const edem = local.find((s) => s.localId === 'local-rec-edem')!;
        edem.name = 'Edem HD';
        edem.updatedAt = Date.now() + 20_000;
        await account.sync({ sources: local, favorites: [], profiles: [], profilesReady: false });
        const pushed = server.pushes.flat();
        expect(pushed).toHaveLength(1);
        expect(pushed[0]).toMatchObject({ id: 'rec-edem', profileId: 'profshow1' });
    });

    it('adds a new local source to the active profile and moves one on request', async () => {
        const server = cloud();
        const key = globalThis.crypto.getRandomValues(new Uint8Array(32));
        await seed(server, key);
        const account = await signedIn(server, key);
        const local: LocalSource[] = [];
        const first = await account.sync({ sources: [], favorites: [], profiles: [], profilesReady: false });
        await applyAll(account, first.ops as never, local, first as never);
        await account.sync({ sources: local, favorites: [], profiles: [], profilesReady: false });

        await account.setActiveProfile('profshow1');
        local.push({ localId: 'mine', type: 'm3u', name: 'ShowTime', url: 'http://m3u.example/show.m3u', updatedAt: 1 });
        await account.sync({ sources: local, favorites: [], profiles: [], profilesReady: false });
        expect(server.pushes.flat().at(-1)).toMatchObject({ profileId: 'profshow1', kind: 'source' });

        await account.moveSource('local-rec-main', 'profstalk');
        await account.sync({ sources: local, favorites: [], profiles: [], profilesReady: false });
        expect(server.records.find((r) => r.id === 'rec-main')?.profileId).toBe('profstalk');
    });

    it('deleting a profile removes only its sources on the next sync, never main', async () => {
        const server = cloud();
        const key = globalThis.crypto.getRandomValues(new Uint8Array(32));
        await seed(server, key);
        const account = await signedIn(server, key);
        const local: LocalSource[] = [];
        const first = await account.sync({ sources: [], favorites: [], profiles: [], profilesReady: false });
        await applyAll(account, first.ops as never, local, first as never);
        await account.sync({ sources: local, favorites: [], profiles: [], profilesReady: false });

        const refused = await account.deleteProfile('profmain1');
        expect(refused.error?.code).toBe('forbidden');
        await account.deleteProfile('profstalk');
        const next = await account.sync({ sources: local, favorites: [], profiles: [], profilesReady: false });
        expect(next.ops.filter((op) => op.op === 'delete-source')).toEqual([
            { op: 'delete-source', recordId: 'rec-stalker', localId: 'local-rec-stalker' },
        ]);
        const status = await account.status();
        expect(status.profiles?.map((p) => p.id)).toEqual(['profmain1', 'profshow1']);
    });

    it('re-reads every record once for links saved by 0.2.2 without a profile', async () => {
        const server = cloud();
        const key = globalThis.crypto.getRandomValues(new Uint8Array(32));
        await seed(server, key);
        const account = await signedIn(server, key);
        const local: LocalSource[] = [];
        const first = await account.sync({ sources: [], favorites: [], profiles: [], profilesReady: false });
        await applyAll(account, first.ops as never, local, first as never);
        // Simulate the old session file.
        const store = (account as unknown as { store: SessionStore }).store;
        for (const link of store.snapshot().sourceLinks) delete link.profileId;
        await account.sync({ sources: local, favorites: [], profiles: [], profilesReady: false });
        const status = await account.status();
        expect(status.sourceProfiles?.['local-rec-stalker']).toBe('profstalk');
        expect(server.pushes.flat().map((c) => [c.id, c.kind, c.profileId])).toEqual([]);
    });

    it('shows the favorites a viewing profile keeps on the TV and writes back there', async () => {
        const server = cloud();
        const key = globalThis.crypto.getRandomValues(new Uint8Array(32));
        await seed(server, key);
        // The TV user watched "Мой плейлист 2" (owned by main) in the
        // second viewing profile and saved favorites there.
        server.records.push({
            id: 'fav-show',
            profileId: 'profshow1',
            kind: 'favorite',
            data: { source: 'rec-main', items: [{ key: 'ch-1', name: 'Канал 1', addedAt: 1 }] },
            secret: null,
            rev: server.bump(),
            updatedAt: 1000,
            deleted: false,
        });
        const account = await signedIn(server, key);
        const local: LocalSource[] = [];
        const first = await account.sync({ sources: [], favorites: [], profiles: [], profilesReady: false });
        const favoriteOps = first.ops.filter((op) => op.op === 'upsert-favorite');
        expect(favoriteOps).toHaveLength(1);
        expect(favoriteOps[0]).toMatchObject({ recordId: 'fav-show', sourceRecordId: 'rec-main' });
        await applyAll(account, first.ops as never, local, first as never);
        await account.sync({ sources: local, favorites: [], profiles: [], profilesReady: false });
        // Nothing is written to the main profile's favorites.
        expect(server.pushes.flat().filter((c) => c.kind === 'favorite')).toEqual([]);
    });
});
