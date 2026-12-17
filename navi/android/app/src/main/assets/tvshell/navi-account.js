(function () {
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
const PBKDF2_ITERATIONS = 310000;
const subtle = () => globalThis.crypto.subtle;

function b64u(bytes) {
  let s = '';
  const b = bytes instanceof Uint8Array ? bytes : new Uint8Array(bytes);
  for (let i = 0; i < b.length; i++) s += String.fromCharCode(b[i]);
  return btoa(s).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}

function unb64u(str) {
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
function newRecoveryCode() {
  const b = rand(24);
  let s = '';
  for (let i = 0; i < 24; i++) s += ALPHABET[b[i] % ALPHABET.length];
  return s.match(/.{4}/g).join('-');
}
const normalizeRecovery = (code) => String(code || '').replace(/[\s-]/g, '').toUpperCase();

async function wrapByPassword(dataKey, password) {
  const salt = rand(16);
  return { keySalt: b64u(salt), wrappedByPassword: b64u(await seal(await passwordKey(password, salt), dataKey)) };
}

/** Keys for a new account. Returns the data key (kept in the browser) and what the server stores. */
async function newAccountKeys(password, recoveryCode) {
  const dataKey = rand(32);
  const rsalt = rand(16);
  const wrappedByRecovery = b64u(concat(rsalt, await seal(await passwordKey(normalizeRecovery(recoveryCode), rsalt), dataKey)));
  const pair = await subtle().generateKey({ name: 'ECDH', namedCurve: 'P-256' }, true, ['deriveBits']);
  const publicKey = b64u(new Uint8Array(await subtle().exportKey('raw', pair.publicKey)));
  const pkcs8 = new Uint8Array(await subtle().exportKey('pkcs8', pair.privateKey));
  const wrappedPrivateKey = b64u(await seal(await aesKey(dataKey), pkcs8));
  return { dataKey, keys: { ...(await wrapByPassword(dataKey, password)), wrappedByRecovery, publicKey, wrappedPrivateKey } };
}

async function unlockWithPassword(keys, password) {
  if (!keys?.wrappedByPassword || !keys.keySalt) throw new Error('no_password_wrap');
  return open(await passwordKey(password, unb64u(keys.keySalt)), unb64u(keys.wrappedByPassword));
}

async function unlockWithRecovery(keys, code) {
  const blob = unb64u(keys.wrappedByRecovery);
  return open(await passwordKey(normalizeRecovery(code), blob.slice(0, 16)), blob.slice(16));
}

async function encryptSecret(dataKey, obj) {
  return b64u(await seal(await aesKey(dataKey), enc.encode(JSON.stringify(obj))));
}

async function decryptSecret(dataKey, secret) {
  if (!secret) return {};
  return JSON.parse(dec.decode(await open(await aesKey(dataKey), unb64u(secret))));
}

/** Hands the data key to another device (TV by code/QR, a new phone) that sent its P-256 public key. */
async function wrapForDevice(dataKey, devicePubB64u) {
  const devicePub = await subtle().importKey('raw', unb64u(devicePubB64u), { name: 'ECDH', namedCurve: 'P-256' }, false, []);
  const eph = await subtle().generateKey({ name: 'ECDH', namedCurve: 'P-256' }, true, ['deriveBits']);
  const shared = await subtle().deriveBits({ name: 'ECDH', public: devicePub }, eph.privateKey, 256);
  const hk = await subtle().importKey('raw', shared, 'HKDF', false, ['deriveKey']);
  const key = await subtle().deriveKey({ name: 'HKDF', hash: 'SHA-256', salt: new Uint8Array(0), info: enc.encode('yai-key-transfer-v1') },
    hk, { name: 'AES-GCM', length: 256 }, false, ['encrypt']);
  const ephPub = new Uint8Array(await subtle().exportKey('raw', eph.publicKey));
  return b64u(concat(ephPub, await seal(key, dataKey)));
}

async function newDeviceKeyPair() {
  return subtle().generateKey({ name: 'ECDH', namedCurve: 'P-256' }, true, ['deriveBits']);
}

async function exportPublicRaw(key) {
  return b64u(new Uint8Array(await subtle().exportKey('raw', key)));
}

async function exportPrivatePkcs8(key) {
  return new Uint8Array(await subtle().exportKey('pkcs8', key));
}

async function importPrivatePkcs8(pkcs8) {
  return subtle().importKey('pkcs8', pkcs8, { name: 'ECDH', namedCurve: 'P-256' }, true, ['deriveBits']);
}

/** The receiving side of wrapForDevice (used by tests; apps do the same in Kotlin). */
async function unwrapOnDevice(devicePrivateKey, wrapped) {
  const blob = unb64u(wrapped);
  const ephPub = await subtle().importKey('raw', blob.slice(0, 65), { name: 'ECDH', namedCurve: 'P-256' }, false, []);
  const shared = await subtle().deriveBits({ name: 'ECDH', public: ephPub }, devicePrivateKey, 256);
  const hk = await subtle().importKey('raw', shared, 'HKDF', false, ['deriveKey']);
  const key = await subtle().deriveKey({ name: 'HKDF', hash: 'SHA-256', salt: new Uint8Array(0), info: enc.encode('yai-key-transfer-v1') },
    hk, { name: 'AES-GCM', length: 256 }, false, ['decrypt']);
  return open(key, blob.slice(65));
}


const SEP = '\u0001';
const DEFAULT_PROFILE = 'default';
const API_BASE = 'https://yaiplayer-api.yai-media-player.workers.dev';

const textEnc = new TextEncoder();

async function sha256(text) {
    const raw = new Uint8Array(await crypto.subtle.digest('SHA-256', textEnc.encode(text)));
    return raw;
}

async function sha256hex(text) {
    return [...(await sha256(text))].map((b) => b.toString(16).padStart(2, '0')).join('');
}

function clean(value) {
    if (value === undefined || value === null) return undefined;
    const text = String(value);
    return text === '' ? undefined : text;
}

function sourceRecord(source) {
    const data = { type: source.type, name: source.name };
    const secret = {};
    if (source.epgUrl) data.epgUrl = source.epgUrl;
    if (source.type === 'm3u') secret.url = source.url;
    else data.url = source.url;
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

function sourceFromRecord(data, secret, localId, updatedAt) {
    const type = data?.type;
    if (type !== 'm3u' && type !== 'xtream' && type !== 'stalker') return null;
    const url = type === 'm3u' ? clean(secret?.url) : clean(data.url);
    if (!url) return null;
    const source = { localId, type, name: clean(data.name) || url, url, updatedAt };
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
            for (const key of ['serial', 'deviceId', 'deviceId2', 'signature']) {
                const value = clean(secret[key]);
                if (value) source[key] = value;
            }
        }
    }
    return source;
}

async function sourceFingerprint(source) {
    const fields = [
        source.type, source.name, source.url, source.username ?? '', source.password ?? '',
        source.mac ?? '', source.serial ?? '', source.deviceId ?? '', source.deviceId2 ?? '',
        source.signature ?? '', source.epgUrl ?? '',
    ];
    return sha256hex(fields.join(SEP));
}

function newRecordId() {
    return crypto.randomUUID();
}

async function favoriteRecordId(profileSid, sourceRid) {
    const hash = await sha256(`${profileSid}|${sourceRid}`);
    return `fav_${[...hash.subarray(0, 16)].map((b) => b.toString(16).padStart(2, '0')).join('')}`;
}

function favoriteItemKey(item) {
    return ['t', 'rid', 'name', 'srid', 'sname', 'season', 'ep']
        .map((key) => (item[key] === undefined || item[key] === null ? '' : String(item[key])))
        .join(SEP);
}

async function favoriteFingerprint(items) {
    return sha256hex(items.map((item) => favoriteItemKey(item)).sort().join('\u0002'));
}

function normalizeFavoriteItems(items) {
    return [...items].sort((a, b) => b.at - a.at).slice(0, 400);
}

function sameSourceIdentity(a, b) {
    if (a.type !== b.type || a.url !== b.url) return false;
    if (a.type === 'stalker') return (a.mac ?? '').toUpperCase() === (b.mac ?? '').toUpperCase();
    return true;
}

function emptySession() {
    return { cursor: 0, sourceLinks: [], favoriteStates: [], profileLinks: [] };
}

function asItems(value) {
    if (!Array.isArray(value)) return [];
    return value.filter((item) => item && typeof item === 'object');
}

function latestAt(items) {
    return items.reduce((max, item) => Math.max(max, item.at || 0), 0);
}

function profileIdFor(localId, state, mainServerId) {
    if (localId === DEFAULT_PROFILE) return mainServerId;
    return state.profileLinks.find((link) => link.localId === localId)?.serverId ?? null;
}

async function readSecret(dataKey, secret) {
    if (!secret) return {};
    try {
        return await decryptSecret(dataKey, secret);
    } catch {
        return null;
    }
}

async function pushChanges(api, token, changes, onConflict, onApplied) {
    if (!changes.length) return;
    const result = await api.postSync(token, changes);
    for (const applied of result.applied || []) await onApplied(applied);
    const retries = [];
    for (const conflict of result.conflicts || []) {
        const retry = await onConflict(conflict);
        if (retry) retries.push(retry);
    }
    if (!retries.length) return;
    const second = await api.postSync(token, retries);
    for (const applied of second.applied || []) await onApplied(applied);
}

async function runSync(state, snapshot, api, token, dataKey) {
    const ops = [];
    let cursor = state.cursor || 0;
    const pulled = [];
    const pulledProfiles = [];
    let more = true;
    while (more) {
        const page = await api.getSync(token, cursor);
        pulled.push(...(page.records || []));
        pulledProfiles.push(...(page.profiles || []));
        cursor = page.cursor;
        more = !!page.more;
        if (!(page.records || []).length && !(page.profiles || []).length) break;
    }

    const profileByServer = new Map(state.profileLinks.map((link) => [link.serverId, link]));
    const profileByLocal = new Map(state.profileLinks.map((link) => [link.localId, link]));
    let main = state.profileLinks.find((link) => link.isMain);

    for (const profile of pulledProfiles) {
        if (profile.deleted) {
            const link = profileByServer.get(profile.id);
            if (link && !link.isMain) {
                ops.push({
                    op: 'delete-profile',
                    serverId: profile.id,
                    localId: link.localId.startsWith('account:') ? undefined : link.localId,
                });
                state.profileLinks = state.profileLinks.filter((item) => item.serverId !== profile.id);
                profileByServer.delete(profile.id);
            }
            continue;
        }
        if (profile.isMain) {
            const link = { serverId: profile.id, localId: DEFAULT_PROFILE, name: profile.name, isMain: true };
            state.profileLinks = [link, ...state.profileLinks.filter((item) => item.serverId !== profile.id && !item.isMain)];
            profileByServer.set(profile.id, link);
            profileByLocal.set(DEFAULT_PROFILE, link);
            main = link;
            state.mainProfileId = profile.id;
            ops.push({ op: 'ensure-profile', serverId: profile.id, name: profile.name, isMain: true, localId: DEFAULT_PROFILE });
            continue;
        }
        const existing = profileByServer.get(profile.id);
        const localId = existing?.localId ?? `account:${profile.id}`;
        const link = { serverId: profile.id, localId, name: profile.name, isMain: false };
        state.profileLinks = [...state.profileLinks.filter((item) => item.serverId !== profile.id), link];
        profileByServer.set(profile.id, link);
        if (snapshot.profilesReady) {
            ops.push({
                op: 'ensure-profile',
                serverId: profile.id,
                name: profile.name,
                isMain: false,
                ...(localId.startsWith('account:') ? {} : { localId }),
            });
        }
    }

    if (!main && state.mainProfileId) {
        main = { serverId: state.mainProfileId, localId: DEFAULT_PROFILE, name: 'Default', isMain: true };
        state.profileLinks = [main, ...state.profileLinks];
    }
    if (!main) {
        const remote = await api.profiles(token);
        const found = (remote || []).find((profile) => profile.isMain && !profile.deleted);
        if (found) {
            main = { serverId: found.id, localId: DEFAULT_PROFILE, name: found.name, isMain: true };
            state.mainProfileId = found.id;
            state.profileLinks = [main, ...state.profileLinks];
        }
    }
    if (!main) throw new Error('no_main_profile');

    if (snapshot.profilesReady) {
        for (const local of snapshot.profiles || []) {
            if (local.isMain || local.localId === DEFAULT_PROFILE) continue;
            if (profileByLocal.has(local.localId)) continue;
            const created = await api.createProfile(token, local.name);
            const link = { serverId: created.id, localId: local.localId, name: created.name, isMain: false };
            state.profileLinks.push(link);
            profileByLocal.set(local.localId, link);
            profileByServer.set(created.id, link);
        }
    }

    const appliedSourceIds = new Set();
    const linkByLocal = new Map(state.sourceLinks.map((link) => [link.localId, link]));
    const linkByRecord = new Map(state.sourceLinks.map((link) => [link.recordId, link]));
    const localById = new Map((snapshot.sources || []).map((source) => [source.localId, source]));

    for (const record of pulled.filter((item) => item.kind === 'source')) {
        const secret = await readSecret(dataKey, record.secret);
        const linked = linkByRecord.get(record.id);
        const local = linked ? localById.get(linked.localId) : undefined;
        if (record.deleted) {
            if (linked && local) ops.push({ op: 'delete-source', recordId: record.id, localId: linked.localId });
            if (linked) {
                linkByRecord.delete(record.id);
                linkByLocal.delete(linked.localId);
            }
            continue;
        }
        const decoded = sourceFromRecord(record.data || {}, secret, linked?.localId ?? '', record.updatedAt);
        if (!decoded) continue;
        const matched = local ?? (snapshot.sources || []).find((source) => !linkByLocal.has(source.localId) && sameSourceIdentity(source, decoded));
        if (!matched) {
            ops.push({
                op: 'upsert-source',
                recordId: record.id,
                source: { ...decoded, localId: '' },
                secrets: secret !== null,
                updatedAt: record.updatedAt,
                rev: record.rev,
            });
            appliedSourceIds.add(record.id);
            continue;
        }
        const fingerprint = await sourceFingerprint(matched);
        const known = linkByLocal.get(matched.localId);
        if (known && known.fingerprint === fingerprint && known.rev === record.rev) continue;
        const localNewer = matched.updatedAt > record.updatedAt && fingerprint !== await sourceFingerprint(decoded);
        if (localNewer) {
            const adopted = { recordId: record.id, localId: matched.localId, fingerprint: '', rev: record.rev, updatedAt: matched.updatedAt };
            linkByLocal.set(matched.localId, adopted);
            linkByRecord.set(record.id, adopted);
            continue;
        }
        ops.push({
            op: 'upsert-source',
            recordId: record.id,
            localId: matched.localId,
            source: { ...decoded, localId: matched.localId },
            secrets: secret !== null,
            updatedAt: record.updatedAt,
            rev: record.rev,
        });
        const adopted = {
            recordId: record.id,
            localId: matched.localId,
            fingerprint: await sourceFingerprint(decoded),
            rev: record.rev,
            updatedAt: record.updatedAt,
        };
        linkByLocal.set(matched.localId, adopted);
        linkByRecord.set(record.id, adopted);
        appliedSourceIds.add(record.id);
    }

    const changes = [];
    const pushedSources = new Map();
    const removedIds = new Set();
    for (const source of snapshot.sources || []) {
        const link = linkByLocal.get(source.localId);
        if (link && appliedSourceIds.has(link.recordId)) continue;
        const fingerprint = await sourceFingerprint(source);
        if (link && link.fingerprint === fingerprint) continue;
        const recordId = link?.recordId ?? newRecordId();
        const built = sourceRecord(source);
        const profileId = profileIdFor(DEFAULT_PROFILE, state, main.serverId);
        changes.push({
            id: recordId,
            profileId,
            kind: 'source',
            data: built.data,
            ...(built.secret ? { secret: await encryptSecret(dataKey, built.secret) } : {}),
            baseRev: link?.rev ?? 0,
        });
        pushedSources.set(recordId, { fingerprint, updatedAt: source.updatedAt, localId: source.localId });
        if (!link) {
            const created = { recordId, localId: source.localId, fingerprint, rev: 0, updatedAt: source.updatedAt };
            linkByLocal.set(source.localId, created);
            linkByRecord.set(recordId, created);
        }
    }
    for (const link of [...linkByLocal.values()]) {
        if (localById.has(link.localId) || appliedSourceIds.has(link.recordId)) continue;
        changes.push({
            id: link.recordId,
            profileId: profileIdFor(DEFAULT_PROFILE, state, main.serverId),
            kind: 'source',
            baseRev: link.rev,
            deleted: true,
        });
    }

    await pushChanges(api, token, changes, async (conflict) => {
        const local = pushedSources.get(conflict.id);
        if (!conflict.server || !local) return null;
        if (local.updatedAt >= conflict.server.updatedAt) {
            const source = localById.get(local.localId);
            if (!source) return null;
            const built = sourceRecord(source);
            return {
                id: conflict.id,
                profileId: profileIdFor(DEFAULT_PROFILE, state, main.serverId),
                kind: 'source',
                data: built.data,
                ...(built.secret ? { secret: await encryptSecret(dataKey, built.secret) } : {}),
                baseRev: conflict.server.rev,
            };
        }
        const secret = await readSecret(dataKey, conflict.server.secret);
        const decoded = sourceFromRecord(conflict.server.data || {}, secret, local.localId, conflict.server.updatedAt);
        if (decoded) {
            ops.push({
                op: 'upsert-source',
                recordId: conflict.id,
                localId: local.localId,
                source: decoded,
                secrets: secret !== null,
                updatedAt: conflict.server.updatedAt,
                rev: conflict.server.rev,
            });
            linkByLocal.set(local.localId, {
                recordId: conflict.id,
                localId: local.localId,
                fingerprint: await sourceFingerprint(decoded),
                rev: conflict.server.rev,
                updatedAt: conflict.server.updatedAt,
            });
            linkByRecord.set(conflict.id, linkByLocal.get(local.localId));
            appliedSourceIds.add(conflict.id);
        }
        pushedSources.delete(conflict.id);
        return null;
    }, (applied) => {
        const meta = pushedSources.get(applied.id);
        if (!meta) {
            removedIds.add(applied.id);
            return;
        }
        const link = { recordId: applied.id, localId: meta.localId, fingerprint: meta.fingerprint, rev: applied.rev, updatedAt: meta.updatedAt };
        linkByLocal.set(meta.localId, link);
        linkByRecord.set(applied.id, link);
    });

    state.sourceLinks = [...linkByLocal.values()].filter((link) => {
        if (localById.has(link.localId)) return true;
        if (appliedSourceIds.has(link.recordId) || removedIds.has(link.recordId)) return false;
        return true;
    });

    const favoriteById = new Map((state.favoriteStates || []).map((item) => [item.id, item]));
    const appliedFavoriteIds = new Set();
    for (const record of pulled.filter((item) => item.kind === 'favorite')) {
        if (record.deleted) {
            const sourceRecordId = clean(record.data?.source) ?? '';
            const link = linkByRecord.get(sourceRecordId);
            ops.push({
                op: 'delete-favorite',
                recordId: record.id,
                localSourceId: link?.localId,
                localProfileId: profileByServer.get(record.profileId)?.localId,
            });
            appliedFavoriteIds.add(record.id);
            favoriteById.delete(record.id);
            continue;
        }
        const items = normalizeFavoriteItems(asItems(record.data?.items));
        const previous = favoriteById.get(record.id);
        if (previous && previous.rev === record.rev) continue;
        const sourceRecordId = clean(record.data?.source) ?? '';
        const link = linkByRecord.get(sourceRecordId);
        const localProfileId = profileByServer.get(record.profileId)?.localId;
        if (localProfileId?.startsWith('account:')) continue;
        ops.push({
            op: 'upsert-favorite',
            recordId: record.id,
            sourceRecordId,
            localSourceId: link?.localId,
            profileServerId: record.profileId,
            localProfileId,
            items,
            rev: record.rev,
        });
        appliedFavoriteIds.add(record.id);
        favoriteById.set(record.id, {
            id: record.id,
            rev: record.rev,
            localFp: await favoriteFingerprint(items),
            keys: items.map((item) => favoriteItemKey(item)),
            items,
        });
    }

    const favoriteChanges = [];
    const pushedFavorites = new Map();
    const sourceRecordByLocal = new Map([...linkByRecord.values()].map((link) => [link.localId, link.recordId]));
    for (const favorite of snapshot.favorites || []) {
        if (!favorite.catalogLoaded) continue;
        const sourceRid = sourceRecordByLocal.get(favorite.localSourceId);
        if (!sourceRid || appliedSourceIds.has(sourceRid)) continue;
        const profileId = profileIdFor(favorite.profileLocalId, state, main.serverId);
        if (!profileId) continue;
        const id = await favoriteRecordId(profileId, sourceRid);
        if (appliedFavoriteIds.has(id)) continue;
        const agreed = favoriteById.get(id);
        const unresolved = new Set(favorite.unresolvedKeys ?? []);
        const localItems = normalizeFavoriteItems(favorite.items || []);
        const localKeys = new Set(localItems.map((item) => favoriteItemKey(item)));
        const agreedKeys = new Set(agreed?.keys ?? []);
        const pending = [...agreedKeys].filter((key) => unresolved.has(key));
        if (pending.length > 0 && [...localKeys].every((key) => agreedKeys.has(key)) && localKeys.size < agreedKeys.size) continue;
        const merged = [...localItems];
        for (const item of asItems(agreed?.items)) {
            const key = favoriteItemKey(item);
            if (unresolved.has(key) && !localKeys.has(key)) merged.push(item);
        }
        const items = normalizeFavoriteItems(merged);
        const fingerprint = await favoriteFingerprint(items);
        if (agreed && agreed.localFp === fingerprint) continue;
        if (!agreed && items.length === 0) continue;
        favoriteChanges.push({
            id,
            profileId,
            kind: 'favorite',
            baseRev: agreed?.rev ?? 0,
            data: { source: sourceRid, items },
        });
        pushedFavorites.set(id, items);
    }

    await pushChanges(api, token, favoriteChanges, async (conflict) => {
        if (!conflict.server) return null;
        const localItems = pushedFavorites.get(conflict.id);
        if (!localItems) return null;
        const serverItems = normalizeFavoriteItems(asItems(conflict.server.data?.items));
        if (latestAt(localItems) >= (conflict.server.updatedAt || latestAt(serverItems))) {
            return {
                id: conflict.id,
                profileId: conflict.server.profileId,
                kind: 'favorite',
                baseRev: conflict.server.rev,
                data: { source: conflict.server.data?.source, items: localItems },
            };
        }
        const sourceRecordId = clean(conflict.server.data?.source) ?? '';
        ops.push({
            op: 'upsert-favorite',
            recordId: conflict.id,
            sourceRecordId,
            localSourceId: linkByRecord.get(sourceRecordId)?.localId,
            profileServerId: conflict.server.profileId,
            localProfileId: profileByServer.get(conflict.server.profileId)?.localId,
            items: serverItems,
            rev: conflict.server.rev,
        });
        favoriteById.set(conflict.id, {
            id: conflict.id,
            rev: conflict.server.rev,
            localFp: await favoriteFingerprint(serverItems),
            keys: serverItems.map((item) => favoriteItemKey(item)),
            items: serverItems,
        });
        pushedFavorites.delete(conflict.id);
        return null;
    }, async (applied) => {
        const items = pushedFavorites.get(applied.id);
        if (!items) return;
        favoriteById.set(applied.id, {
            id: applied.id,
            rev: applied.rev,
            localFp: await favoriteFingerprint(items),
            keys: items.map((item) => favoriteItemKey(item)),
            items,
        });
    });

    state.favoriteStates = [...favoriteById.values()];
    state.cursor = cursor;
    return { ops, pendingCursor: cursor };
}

function bytesToStore(bytes) {
    return bytes ? b64u(bytes) : undefined;
}

function bytesFromStore(text) {
    return text ? unb64u(text) : undefined;
}

function createAccount({ request, storage, qr, now, device }) {
    const key = 'yai.navi.session';
    let data = emptySession();
    let loaded = false;

    function load() {
        if (loaded) return;
        loaded = true;
        try {
            const raw = storage.get(key);
            if (raw) data = { ...emptySession(), ...JSON.parse(raw) };
        } catch {
            data = emptySession();
        }
    }

    function save() {
        storage.set(key, JSON.stringify(data));
    }

    function dataKey() {
        return bytesFromStore(data.dataKey);
    }

    async function status() {
        load();
        const token = data.token;
        const storageKind = 'safe';
        if (data.pair && data.pair.expiresAt > now() && !token) {
            return {
                phase: 'pairing',
                pair: {
                    code: data.pair.code,
                    url: data.pair.url,
                    qrDataUrl: await qr(data.pair.url),
                    expiresAt: data.pair.expiresAt,
                },
                storage: storageKind,
            };
        }
        if (!token) return { phase: 'signedOut', storage: storageKind };
        return {
            phase: dataKey() ? 'signedIn' : 'locked',
            login: data.login,
            accountId: data.accountId,
            storage: storageKind,
        };
    }

    function fail(error) {
        const code = error?.code || (error?.message === 'no_main_profile' ? 'no_main_profile' : 'network');
        return status().then((current) => ({ ...current, error: { code } }));
    }

    const api = {
        async call(method, path, body, token) {
            const response = await request(method, path, body, token);
            let parsed = {};
            if (response.body) {
                try { parsed = JSON.parse(response.body); } catch { parsed = {}; }
            }
            if (response.status >= 400) {
                const err = new Error(parsed?.error?.message || `HTTP ${response.status}`);
                err.code = parsed?.error?.code || 'server_error';
                err.status = response.status;
                throw err;
            }
            return parsed;
        },
        register: (body) => api.call('POST', '/v1/auth/register', { ...body, device }),
        login: (login, password) => api.call('POST', '/v1/auth/login', { login, password, device }),
        recover: (body) => api.call('POST', '/v1/auth/recover', { ...body, device }),
        putKeys: (token, keys) => api.call('PUT', '/v1/keys', keys, token),
        logout: (token) => api.call('POST', '/v1/auth/logout', {}, token),
        profiles: (token) => api.call('GET', '/v1/profiles', undefined, token),
        createProfile: (token, name) => api.call('POST', '/v1/profiles', { name }, token),
        getSync: (token, cursor) => api.call('GET', `/v1/sync?cursor=${cursor}&limit=500`, undefined, token),
        postSync: (token, changes) => api.call('POST', '/v1/sync', { changes }, token),
        pairStart: (devicePub) => api.call('POST', '/v1/pair/start', { device, devicePub }),
        pairPoll: (pollToken) => api.call('POST', '/v1/pair/poll', { pollToken }),
    };

    return {
        async handle(command) {
            load();
            try {
                switch (command.cmd) {
                    case 'status':
                        return await status();
                    case 'register': {
                        const recoveryCode = newRecoveryCode();
                        const made = await newAccountKeys(command.password, recoveryCode);
                        const result = await api.register({
                            login: String(command.login || '').trim().toLowerCase(),
                            password: command.password,
                            recoveryCode,
                            keys: made.keys,
                            profileName: 'Default',
                        });
                        data = {
                            ...emptySession(),
                            token: result.token,
                            dataKey: bytesToStore(made.dataKey),
                            accountId: result.account.id,
                            login: result.account.login,
                            mainProfileId: result.profileId,
                            keys: made.keys,
                            profileLinks: [{ serverId: result.profileId, localId: DEFAULT_PROFILE, name: 'Default', isMain: true }],
                        };
                        save();
                        return { ...(await status()), recoveryCode };
                    }
                    case 'login': {
                        const result = await api.login(String(command.login || '').trim().toLowerCase(), command.password);
                        let opened;
                        try { opened = await unlockWithPassword(result.keys, command.password); } catch { opened = undefined; }
                        data = {
                            ...emptySession(),
                            token: result.token,
                            dataKey: bytesToStore(opened),
                            accountId: result.account.id,
                            login: result.account.login,
                            keys: result.keys,
                        };
                        save();
                        return status();
                    }
                    case 'recover': {
                        const result = await api.recover({
                            login: String(command.login || '').trim().toLowerCase(),
                            recoveryCode: command.recoveryCode,
                            newPassword: command.newPassword,
                        });
                        const opened = await unlockWithRecovery(result.keys, command.recoveryCode);
                        const wrapped = await wrapByPassword(opened, command.newPassword);
                        await api.putKeys(result.token, wrapped);
                        data = {
                            ...emptySession(),
                            token: result.token,
                            dataKey: bytesToStore(opened),
                            accountId: result.account.id,
                            login: result.account.login,
                            keys: { ...result.keys, ...wrapped },
                        };
                        save();
                        return status();
                    }
                    case 'unlock': {
                        const opened = await unlockWithRecovery(data.keys || {}, command.recoveryCode);
                        data.dataKey = bytesToStore(opened);
                        save();
                        return status();
                    }
                    case 'logout': {
                        if (data.token) {
                            try { await api.logout(data.token); } catch { /* local session still goes */ }
                        }
                        data = emptySession();
                        save();
                        return status();
                    }
                    case 'pairStart': {
                        const pair = await newDeviceKeyPair();
                        const devicePub = await exportPublicRaw(pair.publicKey);
                        const pkcs8 = await exportPrivatePkcs8(pair.privateKey);
                        const started = await api.pairStart(devicePub);
                        data.devicePkcs8 = bytesToStore(pkcs8);
                        data.pollToken = started.pollToken;
                        data.pair = { code: started.code, url: started.url, expiresAt: now() + started.expiresIn * 1000 };
                        save();
                        return status();
                    }
                    case 'pairPoll': {
                        if (!data.pollToken) return fail({ code: 'not_found' });
                        const polled = await api.pairPoll(data.pollToken);
                        if (polled.status === 'waiting') return status();
                        if (polled.status === 'expired' || !polled.token || !polled.account) {
                            data.pair = undefined;
                            data.devicePkcs8 = undefined;
                            data.pollToken = undefined;
                            save();
                            return fail({ code: 'expired' });
                        }
                        let opened;
                        const pkcs8 = bytesFromStore(data.devicePkcs8);
                        const wrapped = polled.keys?.wrappedForDevice;
                        if (pkcs8 && wrapped) {
                            const privateKey = await importPrivatePkcs8(pkcs8);
                            opened = await unwrapOnDevice(privateKey, wrapped);
                        }
                        data = {
                            ...emptySession(),
                            token: polled.token,
                            dataKey: bytesToStore(opened),
                            accountId: polled.account.id,
                            login: polled.account.login,
                            keys: polled.keys,
                            mainProfileId: polled.profileId || undefined,
                        };
                        save();
                        return status();
                    }
                    case 'pairCancel':
                        data.pair = undefined;
                        data.devicePkcs8 = undefined;
                        data.pollToken = undefined;
                        save();
                        return status();
                    case 'sync': {
                        const token = data.token;
                        const keyBytes = dataKey();
                        if (!token) return { error: { code: 'unauthorized' }, ops: [] };
                        if (!keyBytes) return { error: { code: 'locked' }, ops: [] };
                        const result = await runSync(data, command.snapshot || {}, api, token, keyBytes);
                        save();
                        return result;
                    }
                    case 'ack': {
                        if (typeof command.cursor === 'number') data.cursor = command.cursor;
                        for (const link of command.sourceLinks || []) {
                            const existing = data.sourceLinks.find((item) => item.recordId === link.recordId);
                            if (existing) existing.localId = link.localId;
                            else data.sourceLinks.push({ recordId: link.recordId, localId: link.localId, fingerprint: '', rev: 0, updatedAt: 0 });
                        }
                        for (const link of command.profileLinks || []) {
                            const existing = data.profileLinks.find((item) => item.serverId === link.serverId);
                            if (existing) existing.localId = link.localId;
                        }
                        save();
                        return status();
                    }
                    default:
                        return fail({ code: 'bad_request' });
                }
            } catch (error) {
                return fail(error);
            }
        },
    };
}

function bootNaviAccount() {
    const root = globalThis;
    if (!root.window || root.window.electron?.yaiAccount) return;
    const storage = {
        get: (name) => root.localStorage.getItem(name),
        set: (name, value) => root.localStorage.setItem(name, value),
    };
    const waiters = new Map();
    let seq = 0;
    root.window.__naviHttpDone = (id, result) => {
        const waiter = waiters.get(id);
        if (!waiter) return;
        waiters.delete(id);
        waiter(result);
    };
    function bridge(op, extra) {
        return new Promise((resolve, reject) => {
            const bridgePort = root.window.NaviHttp;
            if (!bridgePort || typeof bridgePort.postMessage !== 'function') {
                reject(Object.assign(new Error('network'), { code: 'network' }));
                return;
            }
            const id = ++seq;
            const timer = setTimeout(() => {
                waiters.delete(id);
                reject(Object.assign(new Error('network'), { code: 'network' }));
            }, 20000);
            waiters.set(id, (result) => {
                clearTimeout(timer);
                resolve(result);
            });
            bridgePort.postMessage(JSON.stringify({ id, op, ...extra }));
        });
    }
    const kind = root.window.__NAVI_DEVICE_KIND__ === 'tv' ? 'tv' : 'phone';
    const account = createAccount({
        storage,
        now: () => Date.now(),
        device: {
            name: kind === 'tv' ? 'YAiPlayer Navi (TV)' : 'YAiPlayer Navi (Phone)',
            kind,
        },
        qr: async (text) => {
            try {
                const result = await bridge('qr', { text });
                return result?.dataUrl || '';
            } catch {
                return '';
            }
        },
        request: async (method, path, body, token) => {
            const version = root.window.__NAVI_VERSION__ || '0.1.0';
            const result = await bridge('http', {
                method,
                path,
                client: `yai/navi/${version}`,
                authorization: token ? `Bearer ${token}` : '',
                body: body === undefined ? undefined : JSON.stringify(body),
            });
            if (!result || result.ok === false) {
                throw Object.assign(new Error('network'), { code: 'network' });
            }
            return result;
        },
    });
    root.window.electron = root.window.electron || {};
    root.window.electron.yaiAccount = (command) => account.handle(command);
    const paintVersion = () => {
        const version = root.window.__NAVI_VERSION__;
        if (!version) return;
        const node = root.document?.querySelector('[data-test-id="app-version"]');
        if (node && node.textContent.trim() !== version) node.textContent = version;
    };
    root.setInterval(paintVersion, 1000);
}

bootNaviAccount();
})();
