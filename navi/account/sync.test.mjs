import assert from 'node:assert/strict';
import test from 'node:test';
import { createAccount, sourceFromRecord, sourceRecord } from './engine.mjs';

function memory() {
    const box = new Map();
    return { get: (k) => box.get(k) ?? null, set: (k, v) => box.set(k, v) };
}

test('m3u url stays in the secret and stalker fields round-trip', () => {
    const built = sourceRecord({
        type: 'stalker',
        name: 'Portal',
        url: 'http://portal.example/c/',
        mac: '59:41:49:0a:0b:0c',
        username: 'user',
        password: 'secret',
        serial: '1FCAAE0889535',
    });
    assert.equal(built.data.url, 'http://portal.example/c/');
    assert.equal(built.secret.mac, '59:41:49:0A:0B:0C');
    assert.equal(built.secret.password, 'secret');
    const back = sourceFromRecord(built.data, built.secret, 'local-1', 10);
    assert.equal(back.mac, '59:41:49:0A:0B:0C');
    assert.equal(back.password, 'secret');
    const m3u = sourceRecord({ type: 'm3u', name: 'List', url: 'http://list.example/get.php', updatedAt: 1 });
    assert.equal(m3u.data.url, undefined);
    assert.equal(m3u.secret.url, 'http://list.example/get.php');
});

test('logout clears the session and keeps the storage key empty of the token', async () => {
    const storage = memory();
    let calls = 0;
    const account = createAccount({
        storage,
        now: () => 1_700_000_000_000,
        device: { name: 'YAiPlayer Navi (Phone)', kind: 'phone' },
        qr: async (text) => text,
        request: async (method, path) => {
            calls += 1;
            if (path === '/v1/auth/login') {
                return {
                    status: 200,
                    body: JSON.stringify({
                        token: 'token-1',
                        account: { id: 'acc', login: 'ada' },
                        keys: {},
                    }),
                };
            }
            if (path === '/v1/auth/logout') return { status: 200, body: '{}' };
            throw new Error(`${method} ${path}`);
        },
    });
    const signedIn = await account.handle({ cmd: 'login', login: 'Ada', password: 'password1' });
    assert.equal(signedIn.phase, 'locked');
    assert.equal(signedIn.login, 'ada');
    const gone = await account.handle({ cmd: 'logout' });
    assert.equal(gone.phase, 'signedOut');
    assert.equal(JSON.parse(storage.get('yai.navi.session')).token, undefined);
    assert.equal(calls, 2);
});
