/**
 * Device-side encryption, the same bytes as yai-cloud `site/src/keys.js`
 * and Android `AccountCrypto.kt` (docs/SYNC_API.md §4).
 *
 *   dataKey             32 random bytes (AES-256-GCM)
 *   wrappedByPassword   b64u(iv12 | AES-GCM(PBKDF2-SHA256(password, keySalt, 310000), dataKey))
 *   wrappedByRecovery   b64u(salt16 | iv12 | AES-GCM(PBKDF2-SHA256(CODE, salt16, 310000), dataKey))
 *   record secret       b64u(iv12 | AES-GCM(dataKey, UTF-8 JSON))
 *   wrappedForDevice    b64u(ephemeralPub65 | iv12 | AES-GCM(HKDF-SHA256(ECDH, salt ∅, "yai-key-transfer-v1"), dataKey))
 */
const enc = new TextEncoder();
const dec = new TextDecoder();
export const PBKDF2_ITERATIONS = 310_000;
const INFO = enc.encode('yai-key-transfer-v1');

function subtle(): SubtleCrypto {
    const cryptoApi = globalThis.crypto;
    if (!cryptoApi?.subtle) {
        throw new Error('webcrypto_unavailable');
    }
    return cryptoApi.subtle;
}

export function b64u(bytes: Uint8Array): string {
    let s = '';
    for (let i = 0; i < bytes.length; i++) s += String.fromCharCode(bytes[i]);
    return btoa(s).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}

export function unb64u(str: string): Uint8Array {
    const s = String(str)
        .trim()
        .replace(/-/g, '+')
        .replace(/_/g, '/')
        .replace(/=+$/, '');
    const bin = atob(s + '==='.slice((s.length + 3) % 4));
    const out = new Uint8Array(bin.length);
    for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
    return out;
}

const rand = (n: number) => globalThis.crypto.getRandomValues(new Uint8Array(n));

/** A copy whose buffer is a plain ArrayBuffer, which WebCrypto accepts. */
function view(bytes: Uint8Array): ArrayBuffer {
    return bytes.buffer.slice(
        bytes.byteOffset,
        bytes.byteOffset + bytes.byteLength
    ) as ArrayBuffer;
}

export function concat(...parts: Uint8Array[]): Uint8Array {
    const out = new Uint8Array(parts.reduce((sum, part) => sum + part.length, 0));
    let offset = 0;
    for (const part of parts) {
        out.set(part, offset);
        offset += part.length;
    }
    return out;
}

async function passwordKey(secret: string, salt: Uint8Array): Promise<CryptoKey> {
    const base = await subtle().importKey('raw', enc.encode(secret), 'PBKDF2', false, [
        'deriveKey',
    ]);
    return subtle().deriveKey(
        { name: 'PBKDF2', hash: 'SHA-256', salt: view(salt), iterations: PBKDF2_ITERATIONS },
        base,
        { name: 'AES-GCM', length: 256 },
        false,
        ['encrypt', 'decrypt']
    );
}

const aesKey = (raw: Uint8Array) =>
    subtle().importKey('raw', view(raw), 'AES-GCM', false, ['encrypt', 'decrypt']);

async function seal(key: CryptoKey, plain: Uint8Array): Promise<Uint8Array> {
    const iv = rand(12);
    const boxed = new Uint8Array(
        await subtle().encrypt({ name: 'AES-GCM', iv: view(iv) }, key, view(plain))
    );
    return concat(iv, boxed);
}

async function open(key: CryptoKey, sealed: Uint8Array): Promise<Uint8Array> {
    const plain = await subtle().decrypt(
        { name: 'AES-GCM', iv: view(sealed.slice(0, 12)) },
        key,
        view(sealed.slice(12))
    );
    return new Uint8Array(plain);
}

const ALPHABET = 'ABCDEFGHJKMNPQRSTUVWXYZ23456789';

/** 24 characters, shown as 6 groups of 4. Shown once; not stored. */
export function newRecoveryCode(): string {
    const bytes = rand(24);
    let text = '';
    for (let i = 0; i < 24; i++) text += ALPHABET[bytes[i] % ALPHABET.length];
    return text.match(/.{4}/g)!.join('-');
}

export const normalizeRecovery = (code: string) =>
    String(code || '')
        .replace(/[\s-]/g, '')
        .toUpperCase();

export async function wrapByPassword(
    dataKey: Uint8Array,
    password: string
): Promise<{ keySalt: string; wrappedByPassword: string }> {
    const salt = rand(16);
    return {
        keySalt: b64u(salt),
        wrappedByPassword: b64u(await seal(await passwordKey(password, salt), dataKey)),
    };
}

export interface AccountKeyBundle {
    keySalt: string;
    wrappedByPassword: string;
    wrappedByRecovery: string;
    publicKey: string;
    wrappedPrivateKey: string;
}

export async function newAccountKeys(
    password: string,
    recoveryCode: string
): Promise<{ dataKey: Uint8Array; keys: AccountKeyBundle }> {
    const dataKey = rand(32);
    const recoverySalt = rand(16);
    const wrappedByRecovery = b64u(
        concat(
            recoverySalt,
            await seal(
                await passwordKey(normalizeRecovery(recoveryCode), recoverySalt),
                dataKey
            )
        )
    );
    const pair = await subtle().generateKey(
        { name: 'ECDH', namedCurve: 'P-256' },
        true,
        ['deriveBits']
    );
    const publicKey = b64u(new Uint8Array(await subtle().exportKey('raw', pair.publicKey)));
    const pkcs8 = new Uint8Array(await subtle().exportKey('pkcs8', pair.privateKey));
    const wrappedPrivateKey = b64u(await seal(await aesKey(dataKey), pkcs8));
    return {
        dataKey,
        keys: {
            ...(await wrapByPassword(dataKey, password)),
            wrappedByRecovery,
            publicKey,
            wrappedPrivateKey,
        },
    };
}

export async function unlockWithPassword(
    keys: { keySalt?: string | null; wrappedByPassword?: string | null },
    password: string
): Promise<Uint8Array> {
    if (!keys?.wrappedByPassword || !keys.keySalt) throw new Error('no_password_wrap');
    return open(
        await passwordKey(password, unb64u(keys.keySalt)),
        unb64u(keys.wrappedByPassword)
    );
}

export async function unlockWithRecovery(
    keys: { wrappedByRecovery?: string | null },
    code: string
): Promise<Uint8Array> {
    if (!keys?.wrappedByRecovery) throw new Error('no_recovery_wrap');
    const blob = unb64u(keys.wrappedByRecovery);
    return open(
        await passwordKey(normalizeRecovery(code), blob.slice(0, 16)),
        blob.slice(16)
    );
}

export async function encryptSecret(
    dataKey: Uint8Array,
    obj: unknown
): Promise<string> {
    return b64u(await seal(await aesKey(dataKey), enc.encode(JSON.stringify(obj))));
}

export async function decryptSecret(
    dataKey: Uint8Array,
    secret: string
): Promise<Record<string, unknown>> {
    if (!secret) return {};
    const json = dec.decode(await open(await aesKey(dataKey), unb64u(secret)));
    return JSON.parse(json) as Record<string, unknown>;
}

export async function wrapForDevice(
    dataKey: Uint8Array,
    devicePubB64u: string
): Promise<string> {
    const devicePub = await subtle().importKey(
        'raw',
        view(unb64u(devicePubB64u)),
        { name: 'ECDH', namedCurve: 'P-256' },
        false,
        []
    );
    const eph = await subtle().generateKey(
        { name: 'ECDH', namedCurve: 'P-256' },
        true,
        ['deriveBits']
    );
    const shared = await subtle().deriveBits(
        { name: 'ECDH', public: devicePub },
        eph.privateKey,
        256
    );
    const hk = await subtle().importKey('raw', shared, 'HKDF', false, ['deriveKey']);
    const key = await subtle().deriveKey(
        { name: 'HKDF', hash: 'SHA-256', salt: view(new Uint8Array(0)), info: view(INFO) },
        hk,
        { name: 'AES-GCM', length: 256 },
        false,
        ['encrypt']
    );
    const ephPub = new Uint8Array(await subtle().exportKey('raw', eph.publicKey));
    return b64u(concat(ephPub, await seal(key, dataKey)));
}

export async function unwrapOnDevice(
    devicePrivateKey: CryptoKey,
    wrapped: string
): Promise<Uint8Array> {
    const blob = unb64u(wrapped);
    const ephPub = await subtle().importKey(
        'raw',
        view(blob.slice(0, 65)),
        { name: 'ECDH', namedCurve: 'P-256' },
        false,
        []
    );
    const shared = await subtle().deriveBits(
        { name: 'ECDH', public: ephPub },
        devicePrivateKey,
        256
    );
    const hk = await subtle().importKey('raw', shared, 'HKDF', false, ['deriveKey']);
    const key = await subtle().deriveKey(
        { name: 'HKDF', hash: 'SHA-256', salt: view(new Uint8Array(0)), info: view(INFO) },
        hk,
        { name: 'AES-GCM', length: 256 },
        false,
        ['decrypt']
    );
    return open(key, blob.slice(65));
}

export async function importPrivatePkcs8(pkcs8: Uint8Array): Promise<CryptoKey> {
    return subtle().importKey(
        'pkcs8',
        view(pkcs8),
        { name: 'ECDH', namedCurve: 'P-256' },
        true,
        ['deriveBits']
    );
}

export async function newDeviceKeyPair(): Promise<CryptoKeyPair> {
    return subtle().generateKey({ name: 'ECDH', namedCurve: 'P-256' }, true, [
        'deriveBits',
    ]);
}

export async function exportPublicRaw(key: CryptoKey): Promise<string> {
    return b64u(new Uint8Array(await subtle().exportKey('raw', key)));
}

export async function exportPrivatePkcs8(key: CryptoKey): Promise<Uint8Array> {
    return new Uint8Array(await subtle().exportKey('pkcs8', key));
}
