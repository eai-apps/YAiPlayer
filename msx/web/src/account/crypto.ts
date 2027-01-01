var ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
export var PBKDF2_ITERATIONS = 310000;

export function b64u(bytes: Uint8Array): string {
  var bin = "";
  for (var i = 0; i < bytes.length; i++) bin += String.fromCharCode(bytes[i]);
  var b64 = btoa(bin).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/g, "");
  return b64;
}

export function unb64u(s: string): Uint8Array {
  var t = String(s || "").replace(/-/g, "+").replace(/_/g, "/");
  while (t.length % 4) t += "=";
  var bin = atob(t);
  var out = new Uint8Array(bin.length);
  for (var i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
  return out;
}

export function randomBytes(n: number): Uint8Array {
  var out = new Uint8Array(n);
  if (window.crypto && window.crypto.getRandomValues) window.crypto.getRandomValues(out);
  else for (var i = 0; i < n; i++) out[i] = Math.floor(Math.random() * 256);
  return out;
}

function subtleOk(): boolean {
  return typeof crypto !== "undefined" && !!crypto.subtle;
}

// an old TV or a plain http page: no Web Crypto, the same work is done in JavaScript
function soft(): Promise<typeof import("./soft")> {
  return import("./soft");
}

function concat(a: Uint8Array, b: Uint8Array): Uint8Array {
  var o = new Uint8Array(a.length + b.length);
  o.set(a, 0); o.set(b, a.length);
  return o;
}

async function pbkdf2(secret: string, salt: Uint8Array): Promise<Uint8Array> {
  var enc = new TextEncoder();
  if (!subtleOk()) return (await soft()).pbkdf2(enc.encode(secret), salt, PBKDF2_ITERATIONS);
  var key = await crypto.subtle.importKey("raw", enc.encode(secret), "PBKDF2", false, ["deriveBits"]);
  var bits = await crypto.subtle.deriveBits({ name: "PBKDF2", hash: "SHA-256", salt: salt as any, iterations: PBKDF2_ITERATIONS }, key, 256);
  return new Uint8Array(bits);
}

async function seal(keyBytes: Uint8Array, plain: Uint8Array): Promise<Uint8Array> {
  var iv = randomBytes(12);
  if (!subtleOk()) return concat(iv, (await soft()).gcmSeal(keyBytes, iv, plain));
  var key = await crypto.subtle.importKey("raw", keyBytes as any, "AES-GCM", false, ["encrypt"]);
  var buf = await crypto.subtle.encrypt({ name: "AES-GCM", iv: iv as any }, key, plain as any);
  return concat(iv, new Uint8Array(buf));
}

async function openSealed(keyBytes: Uint8Array, sealed: Uint8Array): Promise<Uint8Array> {
  var iv = sealed.slice(0, 12);
  var data = sealed.slice(12);
  if (!subtleOk()) return (await soft()).gcmOpen(keyBytes, iv, data);
  var key = await crypto.subtle.importKey("raw", keyBytes as any, "AES-GCM", false, ["decrypt"]);
  var buf = await crypto.subtle.decrypt({ name: "AES-GCM", iv: iv as any }, key, data as any);
  return new Uint8Array(buf);
}

export async function unlockWithPassword(keySalt: string, wrappedByPassword: string, password: string): Promise<Uint8Array> {
  var key = await pbkdf2(password, unb64u(keySalt));
  return openSealed(key, unb64u(wrappedByPassword));
}

export function normalizeRecovery(code: string): string {
  return String(code || "").replace(/[\s-]/g, "").toUpperCase();
}

export async function unlockWithRecovery(wrappedByRecovery: string, code: string): Promise<Uint8Array> {
  var blob = unb64u(wrappedByRecovery);
  var salt = blob.slice(0, 16);
  var rest = blob.slice(16);
  var key = await pbkdf2(normalizeRecovery(code), salt);
  return openSealed(key, rest);
}

export async function wrapByPassword(dataKey: Uint8Array, password: string): Promise<{ keySalt: string; wrappedByPassword: string }> {
  var salt = randomBytes(16);
  var key = await pbkdf2(password, salt);
  var wrapped = await seal(key, dataKey);
  return { keySalt: b64u(salt), wrappedByPassword: b64u(wrapped) };
}

export async function encryptSecret(dataKey: Uint8Array, json: string): Promise<string> {
  var sealed = await seal(dataKey, new TextEncoder().encode(json));
  return b64u(sealed);
}

export async function decryptSecret(dataKey: Uint8Array, secret: string): Promise<string> {
  var plain = await openSealed(dataKey, unb64u(secret));
  return new TextDecoder().decode(plain);
}

export async function sha256Hex(text: string): Promise<string> {
  var data = new TextEncoder().encode(text);
  var bytes = subtleOk() ? new Uint8Array(await crypto.subtle.digest("SHA-256", data as any)) : (await soft()).sha256(data);
  var hex = "";
  for (var i = 0; i < bytes.length; i++) {
    var h = bytes[i].toString(16);
    hex += h.length < 2 ? "0" + h : h;
  }
  return hex;
}

export async function favoriteRecordId(profileSid: string, sourceRid: string): Promise<string> {
  var hex = await sha256Hex(profileSid + "|" + sourceRid);
  return "fav_" + hex.slice(0, 32);
}

export function newRecoveryCode(): string {
  var b = randomBytes(24);
  var s = "";
  for (var i = 0; i < b.length; i++) s += ALPHABET[b[i] % ALPHABET.length];
  return s.replace(/(.{4})/g, "$1-").replace(/-$/, "");
}

var DEVICE_KEY = "yai.device.wrap";

async function deviceAesKey(): Promise<Uint8Array> {
  var stored = localStorage.getItem(DEVICE_KEY);
  if (stored) return unb64u(stored);
  var k = randomBytes(32);
  localStorage.setItem(DEVICE_KEY, b64u(k));
  return k;
}

export async function sealLocal(plain: string): Promise<string> {
  var key = await deviceAesKey();
  return b64u(await seal(key, new TextEncoder().encode(plain)));
}

export async function openLocal(blob: string): Promise<string> {
  var key = await deviceAesKey();
  var plain = await openSealed(key, unb64u(blob));
  return new TextDecoder().decode(plain);
}

// ---- P-256 key transfer, same bytes as AccountCrypto.kt: ephPub65 | iv12 | GCM(HKDF(ECDH), dataKey) ----
export async function newDeviceKeys(): Promise<{ pub: string; priv: any }> {
  if (!subtleOk()) {
    var k = (await soft()).ecdhKeys(randomBytes);
    return { pub: b64u(k.pub), priv: k.priv };
  }
  var kp: any = await crypto.subtle.generateKey({ name: "ECDH", namedCurve: "P-256" }, false, ["deriveBits"]);
  var raw = new Uint8Array(await crypto.subtle.exportKey("raw", kp.publicKey));
  return { pub: b64u(raw), priv: kp.privateKey };
}

async function hmac(key: Uint8Array, data: Uint8Array): Promise<Uint8Array> {
  if (!subtleOk()) return (await soft()).hmacSha256(key, data);
  var k = await crypto.subtle.importKey("raw", key as any, { name: "HMAC", hash: "SHA-256" }, false, ["sign"]);
  return new Uint8Array(await crypto.subtle.sign("HMAC", k, data as any));
}

export async function unwrapOnDevice(priv: any, wrapped: string): Promise<Uint8Array> {
  var blob = unb64u(wrapped);
  var shared: Uint8Array;
  if (!subtleOk()) shared = (await soft()).ecdhShared(priv, blob.slice(0, 65));
  else {
    var eph = await crypto.subtle.importKey("raw", blob.slice(0, 65) as any, { name: "ECDH", namedCurve: "P-256" }, false, []);
    shared = new Uint8Array(await crypto.subtle.deriveBits({ name: "ECDH", public: eph }, priv, 256));
  }
  var prk = await hmac(new Uint8Array(32), shared);
  var info = new TextEncoder().encode("yai-key-transfer-v1");
  var key = await hmac(prk, concat(info, new Uint8Array([1])));
  return openSealed(key, blob.slice(65));
}
