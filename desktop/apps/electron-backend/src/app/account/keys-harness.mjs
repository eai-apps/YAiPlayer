/**
 * Runs the site reference (keys.reference.js) for the desktop interop test.
 * stdin JSON → stdout JSON. The desktop implementation is not imported here.
 */
import * as keys from './keys.reference.mjs';

const input = JSON.parse(await new Promise((resolve, reject) => {
    const chunks = [];
    process.stdin.on('data', (chunk) => chunks.push(chunk));
    process.stdin.on('end', () => resolve(Buffer.concat(chunks).toString('utf8')));
    process.stdin.on('error', reject);
}));

const dataKey = () => keys.unb64u(input.dataKey);

let out;
if (input.op === 'encryptSecret') {
    out = { secret: await keys.encryptSecret(dataKey(), input.obj) };
} else if (input.op === 'decryptSecret') {
    out = { obj: await keys.decryptSecret(dataKey(), input.secret) };
} else if (input.op === 'wrapByPassword') {
    out = await keys.wrapByPassword(dataKey(), input.password);
} else if (input.op === 'unlockWithPassword') {
    out = { dataKey: keys.b64u(await keys.unlockWithPassword(input.keys, input.password)) };
} else if (input.op === 'newAccountKeys') {
    const made = await keys.newAccountKeys(input.password, input.recoveryCode);
    out = { dataKey: keys.b64u(made.dataKey), keys: made.keys };
} else if (input.op === 'unlockWithRecovery') {
    out = { dataKey: keys.b64u(await keys.unlockWithRecovery(input.keys, input.code)) };
} else if (input.op === 'makeDevice') {
    const pair = await crypto.subtle.generateKey(
        { name: 'ECDH', namedCurve: 'P-256' },
        true,
        ['deriveBits']
    );
    out = {
        publicKey: keys.b64u(new Uint8Array(await crypto.subtle.exportKey('raw', pair.publicKey))),
        pkcs8: keys.b64u(new Uint8Array(await crypto.subtle.exportKey('pkcs8', pair.privateKey))),
    };
} else if (input.op === 'wrapForDevice') {
    out = { wrapped: await keys.wrapForDevice(dataKey(), input.devicePub) };
} else if (input.op === 'unwrapOnDevice') {
    const priv = await crypto.subtle.importKey(
        'pkcs8',
        keys.unb64u(input.pkcs8),
        { name: 'ECDH', namedCurve: 'P-256' },
        true,
        ['deriveBits']
    );
    out = { dataKey: keys.b64u(await keys.unwrapOnDevice(priv, input.wrapped)) };
} else {
    throw new Error(`unknown op ${input.op}`);
}

process.stdout.write(JSON.stringify(out));
