// Encryption of source secrets IN THE BROWSER (docs/SYNC_API.md §4, v1-draft-4). The server never sees the data key,
// the source passwords, tokens or MACs. The same formats are used by the TV and phone apps.
//
//   dataKey              32 random bytes (AES-256-GCM)
//   wrappedByPassword    b64u(iv12 | AES-GCM(PBKDF2-SHA256(password, keySalt, 310000), dataKey))
//   wrappedByRecovery    b64u(salt16 | iv12 | AES-GCM(PBKDF2-SHA256(RECOVERYCODE, salt16, 310000), dataKey))
//   publicKey            b64u(raw P-256 public key, 65 bytes) — the account key pair (bot/site can write secrets later)
//   wrappedPrivateKey    b64u(iv12 | AES-GCM(dataKey, pkcs8 private key))
//   record.secret        b64u(iv12 | AES-GCM(dataKey, UTF-8 JSON))
//   wrappedForDevice     b64u(ephemeralPub65 | iv12 | AES-GCM(HKDF-SHA256(ECDH(eph, devicePub), salt=∅,
//                        info="yai-key-transfer-v1"), dataKey))

const enc = new TextEncoder();
const dec = new TextDecoder();
export const PBKDF2_ITERATIONS = 310000;
const subtle = () => globalThis.crypto.subtle;

export function b64u(bytes) {
  let s = '';
  const b = bytes instanceof Uint8Array ? bytes : new Uint8Array(bytes);
  for (let i = 0; i < b.length; i++) s += String.fromCharCode(b[i]);
  return btoa(s).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}

export function unb64u(str) {
  const s = String(str).replace(/-/g, '+').replace(/_/g, '/');
  const bin = atob(s + '==='.slice((s.length + 3) % 4));
  const out = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
  return out;
}

const rand = (n) => globalThis.crypto.getRandomValues(new Uint8Array(n));
const concat = (...parts) => {
  const out = new Uint8Array(parts.reduce((a, p) => a + p.length, 0));
  let o = 0;
  for (const p of parts) { out.set(p, o); o += p.length; }
  return out;
};

async function passwordKey(secret, salt) {
  const base = await subtle().importKey('raw', enc.encode(secret), 'PBKDF2', false, ['deriveKey']);
  return subtle().deriveKey({ name: 'PBKDF2', hash: 'SHA-256', salt, iterations: PBKDF2_ITERATIONS }, base,
    { name: 'AES-GCM', length: 256 }, false, ['encrypt', 'decrypt']);
}
const aesKey = (raw) => subtle().importKey('raw', raw, 'AES-GCM', false, ['encrypt', 'decrypt']);

async function seal(key, plain) {
  const iv = rand(12);
  return concat(iv, new Uint8Array(await subtle().encrypt({ name: 'AES-GCM', iv }, key, plain)));
}
async function open(key, sealed) {
  return new Uint8Array(await subtle().decrypt({ name: 'AES-GCM', iv: sealed.slice(0, 12) }, key, sealed.slice(12)));
}

/** Recovery code people write down: 24 characters without 0/O and 1/I/L, shown as 6 groups of 4. */
const ALPHABET = 'ABCDEFGHJKMNPQRSTUVWXYZ23456789';
export function newRecoveryCode() {
  const b = rand(24);
  let s = '';
  for (let i = 0; i < 24; i++) s += ALPHABET[b[i] % ALPHABET.length];
  return s.match(/.{4}/g).join('-');
}
export const normalizeRecovery = (code) => String(code || '').replace(/[\s-]/g, '').toUpperCase();

export async function wrapByPassword(dataKey, password) {
  const salt = rand(16);
  return { keySalt: b64u(salt), wrappedByPassword: b64u(await seal(await passwordKey(password, salt), dataKey)) };
}

/** Keys for a new account. Returns the data key (kept in the browser) and what the server stores. */
export async function newAccountKeys(password, recoveryCode) {
  const dataKey = rand(32);
  const rsalt = rand(16);
  const wrappedByRecovery = b64u(concat(rsalt, await seal(await passwordKey(normalizeRecovery(recoveryCode), rsalt), dataKey)));
  const pair = await subtle().generateKey({ name: 'ECDH', namedCurve: 'P-256' }, true, ['deriveBits']);
  const publicKey = b64u(new Uint8Array(await subtle().exportKey('raw', pair.publicKey)));
  const pkcs8 = new Uint8Array(await subtle().exportKey('pkcs8', pair.privateKey));
  const wrappedPrivateKey = b64u(await seal(await aesKey(dataKey), pkcs8));
  return { dataKey, keys: { ...(await wrapByPassword(dataKey, password)), wrappedByRecovery, publicKey, wrappedPrivateKey } };
}

export async function unlockWithPassword(keys, password) {
  if (!keys?.wrappedByPassword || !keys.keySalt) throw new Error('no_password_wrap');
  return open(await passwordKey(password, unb64u(keys.keySalt)), unb64u(keys.wrappedByPassword));
}

export async function unlockWithRecovery(keys, code) {
  const blob = unb64u(keys.wrappedByRecovery);
  return open(await passwordKey(normalizeRecovery(code), blob.slice(0, 16)), blob.slice(16));
}

export async function encryptSecret(dataKey, obj) {
  return b64u(await seal(await aesKey(dataKey), enc.encode(JSON.stringify(obj))));
}

export async function decryptSecret(dataKey, secret) {
  if (!secret) return {};
  return JSON.parse(dec.decode(await open(await aesKey(dataKey), unb64u(secret))));
}

/** Hands the data key to another device (TV by code/QR, a new phone) that sent its P-256 public key. */
export async function wrapForDevice(dataKey, devicePubB64u) {
  const devicePub = await subtle().importKey('raw', unb64u(devicePubB64u), { name: 'ECDH', namedCurve: 'P-256' }, false, []);
  const eph = await subtle().generateKey({ name: 'ECDH', namedCurve: 'P-256' }, true, ['deriveBits']);
  const shared = await subtle().deriveBits({ name: 'ECDH', public: devicePub }, eph.privateKey, 256);
  const hk = await subtle().importKey('raw', shared, 'HKDF', false, ['deriveKey']);
  const key = await subtle().deriveKey({ name: 'HKDF', hash: 'SHA-256', salt: new Uint8Array(0), info: enc.encode('yai-key-transfer-v1') },
    hk, { name: 'AES-GCM', length: 256 }, false, ['encrypt']);
  const ephPub = new Uint8Array(await subtle().exportKey('raw', eph.publicKey));
  return b64u(concat(ephPub, await seal(key, dataKey)));
}

export async function newDeviceKeyPair() {
  return subtle().generateKey({ name: 'ECDH', namedCurve: 'P-256' }, true, ['deriveBits']);
}

export async function exportPublicRaw(key) {
  return b64u(new Uint8Array(await subtle().exportKey('raw', key)));
}

export async function exportPrivatePkcs8(key) {
  return new Uint8Array(await subtle().exportKey('pkcs8', key));
}

export async function importPrivatePkcs8(pkcs8) {
  return subtle().importKey('pkcs8', pkcs8, { name: 'ECDH', namedCurve: 'P-256' }, true, ['deriveBits']);
}

/** The receiving side of wrapForDevice (used by tests; apps do the same in Kotlin). */
export async function unwrapOnDevice(devicePrivateKey, wrapped) {
  const blob = unb64u(wrapped);
  const ephPub = await subtle().importKey('raw', blob.slice(0, 65), { name: 'ECDH', namedCurve: 'P-256' }, false, []);
  const shared = await subtle().deriveBits({ name: 'ECDH', public: ephPub }, devicePrivateKey, 256);
  const hk = await subtle().importKey('raw', shared, 'HKDF', false, ['deriveKey']);
  const key = await subtle().deriveKey({ name: 'HKDF', hash: 'SHA-256', salt: new Uint8Array(0), info: enc.encode('yai-key-transfer-v1') },
    hk, { name: 'AES-GCM', length: 256 }, false, ['decrypt']);
  return open(key, blob.slice(65));
}
