import { createHash, randomUUID } from 'node:crypto';

export type SourceType = 'm3u' | 'xtream' | 'stalker';

export interface LocalSource {
    localId: string;
    type: SourceType;
    name: string;
    url: string;
    epgUrl?: string;
    username?: string;
    password?: string;
    mac?: string;
    serial?: string;
    deviceId?: string;
    deviceId2?: string;
    signature?: string;
    updatedAt: number;
}

export interface FavoriteItem {
    t: 'LIVE' | 'MOVIE' | 'SERIES' | 'EPISODE';
    rid?: string;
    name?: string;
    srid?: string;
    sname?: string;
    season?: number;
    ep?: number;
    at: number;
}

const SEP = '\u0001';

function clean(value: unknown): string | undefined {
    if (value === undefined || value === null) return undefined;
    const text = String(value);
    return text === '' ? undefined : text;
}

/** Open `data` and encrypted `secret`, field for field as `SourceRecords.kt`. */
export function sourceRecord(source: LocalSource): {
    data: Record<string, string>;
    secret?: Record<string, string>;
} {
    const data: Record<string, string> = { type: source.type, name: source.name };
    const secret: Record<string, string> = {};
    if (source.epgUrl) data.epgUrl = source.epgUrl;
    if (source.type === 'm3u') {
        secret.url = source.url;
    } else {
        data.url = source.url;
    }
    if (source.type === 'xtream' || source.type === 'stalker') {
        if (source.username) secret.username = source.username;
        if (source.password) secret.password = source.password;
    }
    if (source.type === 'stalker') {
        if (source.mac) secret.mac = source.mac.toUpperCase();
        if (source.serial) secret.serial = source.serial;
        if (source.deviceId) secret.deviceId = source.deviceId;
        if (source.deviceId2) secret.deviceId2 = source.deviceId2;
        if (source.signature) secret.signature = source.signature;
    }
    return Object.keys(secret).length ? { data, secret } : { data };
}

export function sourceFromRecord(
    data: Record<string, unknown>,
    secret: Record<string, unknown> | null,
    localId: string,
    updatedAt: number
): LocalSource | null {
    const type = data.type;
    if (type !== 'm3u' && type !== 'xtream' && type !== 'stalker') return null;
    const fromSecret = secret ? clean(secret.url) : undefined;
    const url = type === 'm3u' ? fromSecret : clean(data.url);
    if (!url) return null;
    const source: LocalSource = {
        localId,
        type,
        name: clean(data.name) || url,
        url,
        updatedAt,
    };
    const epg = clean(data.epgUrl);
    if (epg) source.epgUrl = epg;
    if (secret) {
        const username = clean(secret.username);
        const password = clean(secret.password);
        if (username) source.username = username;
        if (password) source.password = password;
        if (type === 'stalker') {
            const mac = clean(secret.mac);
            if (mac) source.mac = mac.toUpperCase();
            const serial = clean(secret.serial);
            const deviceId = clean(secret.deviceId);
            const deviceId2 = clean(secret.deviceId2);
            const signature = clean(secret.signature);
            if (serial) source.serial = serial;
            if (deviceId) source.deviceId = deviceId;
            if (deviceId2) source.deviceId2 = deviceId2;
            if (signature) source.signature = signature;
        }
    }
    return source;
}

export function sourceFingerprint(source: LocalSource): string {
    const fields = [
        source.type,
        source.name,
        source.url,
        source.username ?? '',
        source.password ?? '',
        source.mac ?? '',
        source.serial ?? '',
        source.deviceId ?? '',
        source.deviceId2 ?? '',
        source.signature ?? '',
        source.epgUrl ?? '',
    ];
    return createHash('sha256').update(fields.join(SEP)).digest('hex');
}

export function newRecordId(): string {
    return randomUUID();
}

/** `fav_` + the first 16 bytes of SHA-256(profile + "|" + source), hex. */
export function favoriteRecordId(profileSid: string, sourceRid: string): string {
    const hash = createHash('sha256')
        .update(`${profileSid}|${sourceRid}`)
        .digest();
    return `fav_${hash.subarray(0, 16).toString('hex')}`;
}

export function favoriteItemKey(item: FavoriteItem | Record<string, unknown>): string {
    const read = (key: string) => {
        const value = (item as Record<string, unknown>)[key];
        return value === undefined || value === null ? '' : String(value);
    };
    return ['t', 'rid', 'name', 'srid', 'sname', 'season', 'ep'].map(read).join(SEP);
}

export function favoriteFingerprint(items: FavoriteItem[]): string {
    return createHash('sha256')
        .update(
            items
                .map((item) => favoriteItemKey(item))
                .sort()
                .join('\u0002')
        )
        .digest('hex');
}

export function normalizeFavoriteItems(items: FavoriteItem[]): FavoriteItem[] {
    return [...items].sort((a, b) => b.at - a.at).slice(0, 400);
}

/** Address without the parts apps add or drop on their own (case, slashes, portal paths). */
export function identityUrl(type: SourceType, url: string): string {
    const raw = url.trim();
    let parsed: URL;
    try {
        parsed = new URL(/^[a-z][a-z0-9+.-]*:\/\//i.test(raw) ? raw : `http://${raw}`);
    } catch {
        return raw.toLowerCase().replace(/\/+$/, '');
    }
    const port = parsed.port && !['80', '443'].includes(parsed.port) ? `:${parsed.port}` : '';
    const origin = `${parsed.hostname.toLowerCase()}${port}`;
    if (type === 'stalker' || type === 'xtream') {
        // A portal is the same portal at /c, /stalker_portal/c, /server/load.php, /portal.php …
        return origin;
    }
    return `${origin}${parsed.pathname.replace(/\/+$/, '')}${parsed.search}`;
}

export function sameSourceIdentity(a: LocalSource, b: LocalSource): boolean {
    if (a.type !== b.type) return false;
    if (identityUrl(a.type, a.url) !== identityUrl(b.type, b.url)) return false;
    if (a.type === 'stalker') {
        return (a.mac ?? '').toUpperCase() === (b.mac ?? '').toUpperCase();
    }
    if (a.type === 'xtream') {
        return (a.username ?? '') === (b.username ?? '');
    }
    return true;
}
