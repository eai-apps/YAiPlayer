import assert from 'node:assert/strict';
import test from 'node:test';
import * as ours from './crypto.mjs';
import * as reference from '../../desktop/apps/electron-backend/src/app/account/keys.reference.mjs';

test('decrypts a secret sealed by the desktop reference', async () => {
    const dataKey = crypto.getRandomValues(new Uint8Array(32));
    const sealed = await reference.encryptSecret(dataKey, {
        password: 'portal-secret',
        mac: '00:1A:79:11:22:33',
    });
    assert.deepEqual(await ours.decryptSecret(dataKey, sealed), {
        password: 'portal-secret',
        mac: '00:1A:79:11:22:33',
    });
});

test('the reference opens a secret sealed here', async () => {
    const dataKey = crypto.getRandomValues(new Uint8Array(32));
    const secret = await ours.encryptSecret(dataKey, { url: 'https://list.example/get.php?t=1' });
    assert.deepEqual(await reference.decryptSecret(dataKey, secret), {
        url: 'https://list.example/get.php?t=1',
    });
});

test('password wrap matches the reference both ways', async () => {
    const dataKey = crypto.getRandomValues(new Uint8Array(32));
    const wrapped = await ours.wrapByPassword(dataKey, 'correct horse');
    assert.deepEqual(await reference.unlockWithPassword(wrapped, 'correct horse'), dataKey);
    const fromReference = await reference.wrapByPassword(dataKey, 'correct horse');
    assert.deepEqual(await ours.unlockWithPassword(fromReference, 'correct horse'), dataKey);
});

test('device key transfer matches the reference', async () => {
    const dataKey = crypto.getRandomValues(new Uint8Array(32));
    const pair = await ours.newDeviceKeyPair();
    const pub = await ours.exportPublicRaw(pair.publicKey);
    const wrapped = await reference.wrapForDevice(dataKey, pub);
    assert.deepEqual(await ours.unwrapOnDevice(pair.privateKey, wrapped), dataKey);
    const back = await ours.wrapForDevice(dataKey, pub);
    assert.deepEqual(await reference.unwrapOnDevice(pair.privateKey, back), dataKey);
});

test('recovery wrap uses 310000 iterations and round-trips', async () => {
    assert.equal(ours.PBKDF2_ITERATIONS, 310000);
    const made = await ours.newAccountKeys('a-long-password', 'ABCD-EFGH-JKLM-NPQR-STUV-WXYZ');
    const opened = await ours.unlockWithRecovery(made.keys, 'abcd efgh jklm npqr stuv wxyz');
    assert.deepEqual(opened, made.dataKey);
});
