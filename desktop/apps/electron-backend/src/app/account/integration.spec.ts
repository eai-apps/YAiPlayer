import { spawn, type ChildProcess } from 'node:child_process';
import { mkdtemp, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { AccountApi } from './client';
import { AccountHttp, fetchTransport } from './http';
import { memorySecretBox, SessionStore } from './session';
import { AccountService } from './service';

const root = process.env.YAI_CLOUD_ROOT;
const suite = root ? describe : describe.skip;

suite('account sync against a local yai-cloud server', () => {
    jest.setTimeout(180_000);
    let child: ChildProcess;
    let dir: string;
    let base: string;

    function service() {
        const api = new AccountApi(
            new AccountHttp(fetchTransport()),
            base,
            { name: 'YAiPlayer Desktop (Windows)', kind: 'web' },
            'yai/desktop/0.2.0'
        );
        const file = { text: null as string | null };
        const store = new SessionStore(memorySecretBox(), {
            read: async () => file.text,
            write: async (text) => {
                file.text = text;
            },
        });
        return { account: new AccountService(api, store), file };
    }

    beforeAll(async () => {
        dir = await mkdtemp(join(tmpdir(), 'yai-account-'));
        const port = 18000 + Math.floor(Math.random() * 1000);
        base = `http://127.0.0.1:${port}`;
        child = spawn(process.execPath, ['dist/node.js'], {
            cwd: join(root!, 'worker'),
            env: {
                ...process.env,
                DB_PATH: join(dir, 'db.sqlite'),
                PORT: String(port),
                HOST: '127.0.0.1',
                TENANT: 'yai',
            },
            stdio: ['ignore', 'pipe', 'pipe'],
        });
        await new Promise<void>((resolve, reject) => {
            const timer = setTimeout(
                () => reject(new Error('local server did not start')),
                20_000
            );
            const onData = (chunk: Buffer) => {
                if (String(chunk).includes('YAiPlayer server')) {
                    clearTimeout(timer);
                    resolve();
                }
            };
            child.stdout?.on('data', onData);
            child.stderr?.on('data', onData);
            child.on('exit', (code) => {
                clearTimeout(timer);
                reject(new Error(`server exited ${code}`));
            });
        });
    });

    afterAll(async () => {
        child?.kill();
        if (dir) await rm(dir, { recursive: true, force: true });
    });

    it('registers, syncs a stalker password, pairs, and signs out', async () => {
        const first = service();
        const login = `desk${Date.now().toString(36)}`;
        const registered = await first.account.register(login, 'password-1');
        expect(registered.phase).toBe('signedIn');
        expect(registered.recoveryCode).toMatch(/^[A-Z0-9-]{20,}$/);
        expect(first.file.text).not.toContain('password-1');
        expect(first.file.text).not.toContain(registered.recoveryCode!);

        const pushed = await first.account.sync({
            sources: [
                {
                    localId: 'stalker-1',
                    type: 'stalker',
                    name: 'Portal',
                    url: 'http://portal.example/c/',
                    mac: '00:1A:79:10:20:30',
                    password: 'portal-secret',
                    updatedAt: 1_000,
                },
            ],
            favorites: [],
            profiles: [{ localId: 'default', name: 'Default', isMain: true }],
            profilesReady: false,
        });
        expect(pushed.error).toBeUndefined();
        expect(JSON.stringify(pushed)).not.toContain('portal-secret');

        const second = service();
        const signedIn = await second.account.login(login, 'password-1');
        expect(signedIn.phase).toBe('signedIn');
        const pulled = await second.account.sync({
            sources: [],
            favorites: [],
            profiles: [{ localId: 'default', name: 'Default', isMain: true }],
            profilesReady: false,
        });
        const source = (pulled.ops ?? []).find((op) => op.op === 'upsert-source');
        expect(source && source.op === 'upsert-source' && source.source.password).toBe(
            'portal-secret'
        );
        await second.account.ack({
            cursor: pulled.pendingCursor,
            sourceLinks: source && source.op === 'upsert-source'
                ? [{ recordId: source.recordId, localId: 'stalker-2' }]
                : [],
        });

        const withFavorite = await first.account.sync({
            sources: [
                {
                    localId: 'stalker-1',
                    type: 'stalker',
                    name: 'Portal',
                    url: 'http://portal.example/c/',
                    mac: '00:1A:79:10:20:30',
                    password: 'portal-secret',
                    updatedAt: 1_000,
                },
            ],
            favorites: [
                {
                    localSourceId: 'stalker-1',
                    profileLocalId: 'default',
                    catalogLoaded: true,
                    items: [{ t: 'LIVE', rid: '7', name: 'News', at: 50 }],
                },
            ],
            profiles: [{ localId: 'default', name: 'Default', isMain: true }],
            profilesReady: false,
        });
        expect(withFavorite.error).toBeUndefined();

        const seen = await second.account.sync({
            sources: [
                {
                    localId: 'stalker-2',
                    type: 'stalker',
                    name: 'Portal',
                    url: 'http://portal.example/c/',
                    mac: '00:1A:79:10:20:30',
                    password: 'portal-secret',
                    updatedAt: 1_000,
                },
            ],
            favorites: [
                {
                    localSourceId: 'stalker-2',
                    profileLocalId: 'default',
                    catalogLoaded: true,
                    items: [],
                },
            ],
            profiles: [{ localId: 'default', name: 'Default', isMain: true }],
            profilesReady: false,
        });
        const favorite = (seen.ops ?? []).find((op) => op.op === 'upsert-favorite');
        expect(favorite && favorite.op === 'upsert-favorite' && favorite.items[0].name).toBe(
            'News'
        );

        const back = await second.account.sync({
            sources: [
                {
                    localId: 'stalker-2',
                    type: 'stalker',
                    name: 'Portal',
                    url: 'http://portal.example/c/',
                    mac: '00:1A:79:10:20:30',
                    password: 'portal-secret',
                    updatedAt: 1_000,
                },
            ],
            favorites: [
                {
                    localSourceId: 'stalker-2',
                    profileLocalId: 'default',
                    catalogLoaded: true,
                    items: [
                        { t: 'LIVE', rid: '7', name: 'News', at: 50 },
                        { t: 'MOVIE', rid: '8', name: 'Film', at: 60 },
                    ],
                },
            ],
            profiles: [{ localId: 'default', name: 'Default', isMain: true }],
            profilesReady: false,
        });
        expect(back.error).toBeUndefined();
        const roundTrip = await first.account.sync({
            sources: [
                {
                    localId: 'stalker-1',
                    type: 'stalker',
                    name: 'Portal',
                    url: 'http://portal.example/c/',
                    mac: '00:1A:79:10:20:30',
                    password: 'portal-secret',
                    updatedAt: 1_000,
                },
            ],
            favorites: [
                {
                    localSourceId: 'stalker-1',
                    profileLocalId: 'default',
                    catalogLoaded: true,
                    items: [{ t: 'LIVE', rid: '7', name: 'News', at: 50 }],
                },
            ],
            profiles: [{ localId: 'default', name: 'Default', isMain: true }],
            profilesReady: false,
        });
        const movie = (roundTrip.ops ?? []).find((op) => op.op === 'upsert-favorite');
        expect(
            movie &&
                movie.op === 'upsert-favorite' &&
                movie.items.some((item) => item.name === 'Film')
        ).toBe(true);

        const pairing = service();
        const started = await pairing.account.pairStart();
        expect(started.phase).toBe('pairing');
        expect(started.pair?.code).toMatch(/^[A-Z0-9]{3}-[A-Z0-9]{3}$/);
        const confirmed = await first.account.confirmPair(started.pair!.code);
        expect(confirmed.error).toBeUndefined();
        const polled = await pairing.account.pairPoll();
        expect(polled.phase).toBe('signedIn');
        expect(polled.login).toBe(login);
        const pairedSync = await pairing.account.sync({
            sources: [],
            favorites: [],
            profiles: [{ localId: 'default', name: 'Default', isMain: true }],
            profilesReady: false,
        });
        const pairedSource = (pairedSync.ops ?? []).find((op) => op.op === 'upsert-source');
        expect(
            pairedSource &&
                pairedSource.op === 'upsert-source' &&
                pairedSource.source.password
        ).toBe('portal-secret');

        const signedOut = await first.account.logout();
        expect(signedOut.phase).toBe('signedOut');
        expect(first.file.text).not.toContain('portal-secret');
    });
});
