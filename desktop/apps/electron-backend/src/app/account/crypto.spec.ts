import { spawnSync } from 'node:child_process';
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import {
    b64u,
    decryptSecret,
    encryptSecret,
    exportPrivatePkcs8,
    exportPublicRaw,
    importPrivatePkcs8,
    newAccountKeys,
    newDeviceKeyPair,
    unlockWithPassword,
    unlockWithRecovery,
    unwrapOnDevice,
    wrapByPassword,
    wrapForDevice,
} from './crypto';

const harness = join(__dirname, 'keys-harness.mjs');

function reference(payload: unknown): any {
    const run = spawnSync(process.execPath, [harness], {
        input: JSON.stringify(payload),
        encoding: 'utf8',
    });
    if (run.status !== 0) {
        throw new Error(run.stderr || run.stdout || `harness exit ${run.status}`);
    }
    return JSON.parse(run.stdout);
}

describe('account crypto matches site/src/keys.js', () => {
    jest.setTimeout(120_000);

    it('keeps the reference module next to the test', () => {
        const source = readFileSync(join(__dirname, 'keys.reference.mjs'), 'utf8');
        expect(source).toContain('yai-key-transfer-v1');
        expect(source).toContain('310000');
    });

    it('decrypts a secret sealed by keys.js', async () => {
        const dataKey = globalThis.crypto.getRandomValues(new Uint8Array(32));
        const sealed = reference({
            op: 'encryptSecret',
            dataKey: b64u(dataKey),
            obj: { password: 'portal-secret', mac: '00:1A:79:11:22:33' },
        });
        await expect(decryptSecret(dataKey, sealed.secret)).resolves.toEqual({
            password: 'portal-secret',
            mac: '00:1A:79:11:22:33',
        });
    });

    it('lets keys.js decrypt a secret sealed on the desktop', async () => {
        const dataKey = globalThis.crypto.getRandomValues(new Uint8Array(32));
        const secret = await encryptSecret(dataKey, { url: 'https://list.example/get.php?t=1' });
        const opened = reference({
            op: 'decryptSecret',
            dataKey: b64u(dataKey),
            secret,
        });
        expect(opened.obj).toEqual({ url: 'https://list.example/get.php?t=1' });
    });

    it('opens a desktop password wrap with keys.js and the reverse', async () => {
        const dataKey = globalThis.crypto.getRandomValues(new Uint8Array(32));
        const wrapped = await wrapByPassword(dataKey, 'correct horse');
        const fromSite = reference({
            op: 'unlockWithPassword',
            keys: wrapped,
            password: 'correct horse',
        });
        expect(fromSite.dataKey).toBe(b64u(dataKey));

        const siteWrap = reference({
            op: 'wrapByPassword',
            dataKey: b64u(dataKey),
            password: 'correct horse',
        });
        const opened = await unlockWithPassword(siteWrap, 'correct horse');
        expect(b64u(opened)).toBe(b64u(dataKey));
    });

    it('opens recovery wraps in both directions', async () => {
        const made = await newAccountKeys('password-1', 'abcd-efgh-jkmn-pqrs-tuvw-xyz2');
        const fromSite = reference({
            op: 'unlockWithRecovery',
            keys: made.keys,
            code: 'ABCD EFGH JKMN PQRS TUVW XYZ2',
        });
        expect(fromSite.dataKey).toBe(b64u(made.dataKey));

        const site = reference({
            op: 'newAccountKeys',
            password: 'password-1',
            recoveryCode: 'abcd-efgh-jkmn-pqrs-tuvw-xyz2',
        });
        const opened = await unlockWithRecovery(site.keys, 'abcd-efgh-jkmn-pqrs-tuvw-xyz2');
        expect(b64u(opened)).toBe(site.dataKey);
        const byPassword = await unlockWithPassword(site.keys, 'password-1');
        expect(b64u(byPassword)).toBe(site.dataKey);
    });

    it('transfers the data key with ECDH both ways', async () => {
        const dataKey = globalThis.crypto.getRandomValues(new Uint8Array(32));
        const desktop = await newDeviceKeyPair();
        const devicePub = await exportPublicRaw(desktop.publicKey);
        const wrappedBySite = reference({
            op: 'wrapForDevice',
            dataKey: b64u(dataKey),
            devicePub,
        });
        const opened = await unwrapOnDevice(desktop.privateKey, wrappedBySite.wrapped);
        expect(b64u(opened)).toBe(b64u(dataKey));

        const siteDevice = reference({ op: 'makeDevice' });
        const wrappedByDesktop = await wrapForDevice(dataKey, siteDevice.publicKey);
        const siteOpened = reference({
            op: 'unwrapOnDevice',
            pkcs8: siteDevice.pkcs8,
            wrapped: wrappedByDesktop,
        });
        expect(siteOpened.dataKey).toBe(b64u(dataKey));

        const exported = await exportPrivatePkcs8(desktop.privateKey);
        const reimported = await importPrivatePkcs8(exported);
        const again = await unwrapOnDevice(reimported, wrappedBySite.wrapped);
        expect(b64u(again)).toBe(b64u(dataKey));
    });
});
