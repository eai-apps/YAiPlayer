/** Same rules as Android `StalkerDeviceDerivation` and the desktop helper. */

export const MAG_MAC_PREFIX = '00:1A:79';
export const RELIABLE_MAC_PREFIX = '59:41:49';

const MAC_PATTERN = /^[0-9A-F]{2}(?::[0-9A-F]{2}){5}$/;

function byteHex(random) {
    const value = Math.min(255, Math.max(0, Math.floor(random() * 256)));
    return value.toString(16).toUpperCase().padStart(2, '0');
}

function macWithPrefix(prefix, random) {
    const tail = [0, 1, 2].map(() => byteHex(random)).join(':');
    return `${prefix}:${tail}`;
}

export function randomMac(random = Math.random) {
    return macWithPrefix(MAG_MAC_PREFIX, random);
}

export function reliableMac(random = Math.random) {
    return macWithPrefix(RELIABLE_MAC_PREFIX, random);
}

export function isCanonicalMac(value) {
    return MAC_PATTERN.test(String(value || ''));
}

function add32(a, b) {
    return (a + b) >>> 0;
}

function rotl(x, n) {
    return (x << n) | (x >>> (32 - n));
}

/** MD5, because WebCrypto does not offer it. Same bytes as Java MessageDigest. */
function md5Hex(text) {
    const data = new TextEncoder().encode(text);
    const bitLen = data.length * 8;
    const withPad = new Uint8Array(((data.length + 9 + 63) >> 6) << 6);
    withPad.set(data);
    withPad[data.length] = 0x80;
    const view = new DataView(withPad.buffer);
    view.setUint32(withPad.length - 8, bitLen >>> 0, true);
    view.setUint32(withPad.length - 4, Math.floor(bitLen / 0x100000000), true);
    let a0 = 0x67452301;
    let b0 = 0xefcdab89;
    let c0 = 0x98badcfe;
    let d0 = 0x10325476;
    const s = [7, 12, 17, 22, 5, 9, 14, 20, 4, 11, 16, 23, 6, 10, 15, 21];
    const k = new Uint32Array(64);
    for (let i = 0; i < 64; i++) k[i] = Math.floor(Math.abs(Math.sin(i + 1)) * 0x100000000);
    for (let offset = 0; offset < withPad.length; offset += 64) {
        const m = new Uint32Array(16);
        for (let i = 0; i < 16; i++) m[i] = view.getUint32(offset + i * 4, true);
        let a = a0;
        let b = b0;
        let c = c0;
        let d = d0;
        for (let i = 0; i < 64; i++) {
            let f;
            let g;
            if (i < 16) {
                f = (b & c) | (~b & d);
                g = i;
            } else if (i < 32) {
                f = (d & b) | (~d & c);
                g = (5 * i + 1) % 16;
            } else if (i < 48) {
                f = b ^ c ^ d;
                g = (3 * i + 5) % 16;
            } else {
                f = c ^ (b | ~d);
                g = (7 * i) % 16;
            }
            f = add32(add32(add32(f, a), k[i]), m[g]);
            a = d;
            d = c;
            c = b;
            b = add32(b, rotl(f, s[(i >> 4) * 4 + (i % 4)]));
        }
        a0 = add32(a0, a);
        b0 = add32(b0, b);
        c0 = add32(c0, c);
        d0 = add32(d0, d);
    }
    const out = new DataView(new ArrayBuffer(16));
    out.setUint32(0, a0, true);
    out.setUint32(4, b0, true);
    out.setUint32(8, c0, true);
    out.setUint32(12, d0, true);
    return [...new Uint8Array(out.buffer)].map((b) => b.toString(16).toUpperCase().padStart(2, '0')).join('');
}

async function digestHex(algorithm, text) {
    if (algorithm === 'MD5') return md5Hex(text);
    const bytes = new TextEncoder().encode(text);
    const raw = new Uint8Array(await crypto.subtle.digest(algorithm, bytes));
    return [...raw].map((b) => b.toString(16).toUpperCase().padStart(2, '0')).join('');
}

/** serial = first 13 of MD5(MAC), deviceId = SHA-256(MAC), deviceId2 = SHA-256(serial). */
export async function identityFor(canonicalMac) {
    const mac = String(canonicalMac || '').trim().toUpperCase();
    if (!isCanonicalMac(mac)) return null;
    const md5 = await digestHex('MD5', mac);
    const serialNumber = md5.slice(0, 13);
    const deviceId = await digestHex('SHA-256', mac);
    const deviceId2 = await digestHex('SHA-256', serialNumber);
    return { serialNumber, deviceId, deviceId2 };
}
