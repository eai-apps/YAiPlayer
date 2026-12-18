import { normalizeStalkerMacAddress } from './stalker-mac-address.util';
import {
    hashStalkerProtocolValue,
    STALKER_HASH_ALGORITHM,
} from './stalker-protocol-hash.util';

/** MAG vendor prefix used by ordinary set-top boxes. */
export const MAG_MAC_PREFIX = '00:1A:79';

/**
 * YAiPlayer prefix: ASCII "YAI" as three bytes. It does not collide with
 * real MAG boxes (`00:1A:79`).
 */
export const RELIABLE_MAC_PREFIX = '59:41:49';

const MAC_PATTERN = /^[0-9A-F]{2}(?::[0-9A-F]{2}){5}$/;

export interface YaiStalkerIdentity {
    serialNumber: string;
    deviceId: string;
    deviceId2: string;
}

function randomByte(random: () => number): string {
    const value = Math.min(255, Math.max(0, Math.floor(random() * 256)));

    return value.toString(16).toUpperCase().padStart(2, '0');
}

function macWithPrefix(prefix: string, random: () => number): string {
    const tail = [0, 1, 2].map(() => randomByte(random)).join(':');

    return `${prefix}:${tail}`;
}

/** A random MAC with the MAG prefix, canonical `AA:BB:CC:DD:EE:FF` form. */
export function randomMac(random: () => number = Math.random): string {
    return macWithPrefix(MAG_MAC_PREFIX, random);
}

/** A "reliable" MAC: `59:41:49` plus three random bytes. */
export function reliableMac(random: () => number = Math.random): string {
    return macWithPrefix(RELIABLE_MAC_PREFIX, random);
}

export function isCanonicalMac(value: string): boolean {
    return MAC_PATTERN.test(value);
}

/**
 * Serial number, device id and device id 2 for a MAC.
 *
 * Same rules as the Android player (`StalkerDeviceDerivation.identityFor`):
 * serial is the first 13 characters of uppercase MD5(MAC), device id is
 * uppercase SHA-256(MAC), device id 2 is uppercase SHA-256(serial).
 * The same MAC always yields the same identity.
 */
export async function identityFor(
    canonicalMac: string | null | undefined
): Promise<YaiStalkerIdentity | null> {
    const mac = normalizeStalkerMacAddress(canonicalMac);
    if (!mac) {
        return null;
    }

    const digest = await hashStalkerProtocolValue(
        mac,
        STALKER_HASH_ALGORITHM.MD5
    );
    const serialNumber = digest.slice(0, 13);
    const [deviceId, deviceId2] = await Promise.all([
        hashStalkerProtocolValue(mac, STALKER_HASH_ALGORITHM.SHA256),
        hashStalkerProtocolValue(
            serialNumber,
            STALKER_HASH_ALGORITHM.SHA256
        ),
    ]);

    return { serialNumber, deviceId, deviceId2 };
}
