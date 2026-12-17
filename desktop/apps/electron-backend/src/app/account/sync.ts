import { AccountApi, AccountRecord, SyncChange } from './client';
import { decryptSecret, encryptSecret } from './crypto';
import {
    FavoriteItem,
    LocalSource,
    favoriteFingerprint,
    favoriteItemKey,
    favoriteRecordId,
    newRecordId,
    normalizeFavoriteItems,
    sameSourceIdentity,
    sourceFingerprint,
    sourceFromRecord,
    sourceRecord,
} from './records';
import { FavoriteState, ProfileLink, SessionData, SourceLink } from './session';

export interface LocalFavorite {
    localSourceId: string;
    /** IPTVnator profile id. The account's main profile is `default`. */
    profileLocalId: string;
    items: FavoriteItem[];
    /** False while the source's channel list is not loaded yet. */
    catalogLoaded: boolean;
    /** Server item keys that are still waiting for a channel row. */
    unresolvedKeys?: string[];
}

export interface LocalProfile {
    localId: string;
    name: string;
    isMain: boolean;
}

export interface SyncSnapshot {
    sources: LocalSource[];
    favorites: LocalFavorite[];
    profiles: LocalProfile[];
    /** IPTVnator profiles can be created only when their client is ready. */
    profilesReady: boolean;
}

export type ApplyOp =
    | {
          op: 'upsert-source';
          recordId: string;
          localId?: string;
          source: LocalSource;
          secrets: boolean;
          updatedAt: number;
          rev: number;
      }
    | { op: 'delete-source'; recordId: string; localId: string }
    | {
          op: 'upsert-favorite';
          recordId: string;
          sourceRecordId: string;
          localSourceId?: string;
          profileServerId: string;
          localProfileId?: string;
          items: FavoriteItem[];
          rev: number;
      }
    | {
          op: 'delete-favorite';
          recordId: string;
          localSourceId?: string;
          localProfileId?: string;
      }
    | {
          op: 'ensure-profile';
          serverId: string;
          name: string;
          isMain: boolean;
          localId?: string;
      }
    | { op: 'delete-profile'; serverId: string; localId?: string };

export interface SyncResult {
    ops: ApplyOp[];
    pendingCursor: number;
}

const DEFAULT_PROFILE = 'default';

export async function runSync(
    state: SessionData,
    snapshot: SyncSnapshot,
    api: AccountApi,
    token: string,
    dataKey: Uint8Array
): Promise<SyncResult> {
    const ops: ApplyOp[] = [];
    let cursor = state.cursor;
    const pulled: AccountRecord[] = [];
    const pulledProfiles: SessionData['profileLinks'] extends infer _T
        ? Array<{
              id: string;
              name: string;
              isMain: boolean;
              rev: number;
              updatedAt: number;
              deleted: boolean;
          }>
        : never = [];
    let more = true;
    while (more) {
        const page = await api.getSync(token, cursor);
        pulled.push(...page.records);
        pulledProfiles.push(...page.profiles);
        cursor = page.cursor;
        more = page.more;
        if (!page.records.length && !page.profiles.length) break;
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
                state.profileLinks = state.profileLinks.filter(
                    (item) => item.serverId !== profile.id
                );
                profileByServer.delete(profile.id);
            }
            continue;
        }
        if (profile.isMain) {
            const link: ProfileLink = {
                serverId: profile.id,
                localId: DEFAULT_PROFILE,
                name: profile.name,
                isMain: true,
            };
            state.profileLinks = [
                link,
                ...state.profileLinks.filter((item) => item.serverId !== profile.id && !item.isMain),
            ];
            profileByServer.set(profile.id, link);
            profileByLocal.set(DEFAULT_PROFILE, link);
            main = link;
            state.mainProfileId = profile.id;
            ops.push({
                op: 'ensure-profile',
                serverId: profile.id,
                name: profile.name,
                isMain: true,
                localId: DEFAULT_PROFILE,
            });
            continue;
        }
        const existing = profileByServer.get(profile.id);
        const localId = existing?.localId ?? `account:${profile.id}`;
        const link: ProfileLink = {
            serverId: profile.id,
            localId,
            name: profile.name,
            isMain: false,
        };
        state.profileLinks = [
            ...state.profileLinks.filter((item) => item.serverId !== profile.id),
            link,
        ];
        profileByServer.set(profile.id, link);
        if (snapshot.profilesReady && !localId.startsWith('account:')) {
            ops.push({
                op: 'ensure-profile',
                serverId: profile.id,
                name: profile.name,
                isMain: false,
                localId,
            });
        } else if (snapshot.profilesReady) {
            ops.push({
                op: 'ensure-profile',
                serverId: profile.id,
                name: profile.name,
                isMain: false,
            });
        }
    }

    if (!main && state.mainProfileId) {
        main = {
            serverId: state.mainProfileId,
            localId: DEFAULT_PROFILE,
            name: 'Default',
            isMain: true,
        };
        state.profileLinks = [main, ...state.profileLinks];
    }
    if (!main) {
        const remote = await api.profiles(token);
        const found = remote.find((profile) => profile.isMain && !profile.deleted);
        if (found) {
            main = {
                serverId: found.id,
                localId: DEFAULT_PROFILE,
                name: found.name,
                isMain: true,
            };
            state.mainProfileId = found.id;
            state.profileLinks = [main, ...state.profileLinks];
        }
    }
    if (!main) throw new Error('no_main_profile');

    if (snapshot.profilesReady) {
        for (const local of snapshot.profiles) {
            if (local.isMain || local.localId === DEFAULT_PROFILE) continue;
            if (profileByLocal.has(local.localId)) continue;
            const created = await api.createProfile(token, local.name);
            const link: ProfileLink = {
                serverId: created.id,
                localId: local.localId,
                name: created.name,
                isMain: false,
            };
            state.profileLinks.push(link);
            profileByLocal.set(local.localId, link);
            profileByServer.set(created.id, link);
        }
    }

    const appliedSourceIds = new Set<string>();
    const links = [...state.sourceLinks];
    const linkByLocal = new Map(links.map((link) => [link.localId, link]));
    const linkByRecord = new Map(links.map((link) => [link.recordId, link]));
    const localById = new Map(snapshot.sources.map((source) => [source.localId, source]));

    for (const record of pulled.filter((item) => item.kind === 'source')) {
        const secret = await readSecret(dataKey, record.secret);
        const linked = linkByRecord.get(record.id);
        const local = linked ? localById.get(linked.localId) : undefined;
        if (record.deleted) {
            if (linked && local) {
                ops.push({ op: 'delete-source', recordId: record.id, localId: linked.localId });
            }
            if (linked) {
                linkByRecord.delete(record.id);
                linkByLocal.delete(linked.localId);
            }
            continue;
        }
        const decoded = sourceFromRecord(
            record.data,
            secret,
            linked?.localId ?? '',
            record.updatedAt
        );
        if (!decoded) continue;
        const matched =
            local ??
            snapshot.sources.find(
                (source) =>
                    !linkByLocal.has(source.localId) && sameSourceIdentity(source, decoded)
            );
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
        const fingerprint = sourceFingerprint(matched);
        const known = linkByLocal.get(matched.localId);
        if (known && known.fingerprint === fingerprint && known.rev === record.rev) {
            continue;
        }
        const localNewer = matched.updatedAt > record.updatedAt && fingerprint !== sourceFingerprint(decoded);
        if (localNewer) {
            const adopted: SourceLink = {
                recordId: record.id,
                localId: matched.localId,
                fingerprint: '',
                rev: record.rev,
                updatedAt: matched.updatedAt,
            };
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
        const adopted: SourceLink = {
            recordId: record.id,
            localId: matched.localId,
            fingerprint: sourceFingerprint(decoded),
            rev: record.rev,
            updatedAt: record.updatedAt,
        };
        linkByLocal.set(matched.localId, adopted);
        linkByRecord.set(record.id, adopted);
        appliedSourceIds.add(record.id);
    }

    const changes: SyncChange[] = [];
    const pushedSources = new Map<string, { fingerprint: string; updatedAt: number; localId: string }>();
    const removedIds = new Set<string>();

    for (const source of snapshot.sources) {
        const link = linkByLocal.get(source.localId);
        if (link && appliedSourceIds.has(link.recordId)) continue;
        const fingerprint = sourceFingerprint(source);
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
        pushedSources.set(recordId, {
            fingerprint,
            updatedAt: source.updatedAt,
            localId: source.localId,
        });
        if (!link) {
            const created: SourceLink = {
                recordId,
                localId: source.localId,
                fingerprint,
                rev: 0,
                updatedAt: source.updatedAt,
            };
            linkByLocal.set(source.localId, created);
            linkByRecord.set(recordId, created);
        }
    }

    for (const link of [...linkByLocal.values()]) {
        if (localById.has(link.localId)) continue;
        if (appliedSourceIds.has(link.recordId)) continue;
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
                ...(built.secret
                    ? { secret: await encryptSecret(dataKey, built.secret) }
                    : {}),
                baseRev: conflict.server.rev,
            };
        }
        const secret = await readSecret(dataKey, conflict.server.secret);
        const decoded = sourceFromRecord(
            conflict.server.data,
            secret,
            local.localId,
            conflict.server.updatedAt
        );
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
            const adopted: SourceLink = {
                recordId: conflict.id,
                localId: local.localId,
                fingerprint: sourceFingerprint(decoded),
                rev: conflict.server.rev,
                updatedAt: conflict.server.updatedAt,
            };
            linkByLocal.set(local.localId, adopted);
            linkByRecord.set(conflict.id, adopted);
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
        const link: SourceLink = {
            recordId: applied.id,
            localId: meta.localId,
            fingerprint: meta.fingerprint,
            rev: applied.rev,
            updatedAt: meta.updatedAt,
        };
        linkByLocal.set(meta.localId, link);
        linkByRecord.set(applied.id, link);
    });

    state.sourceLinks = [...linkByLocal.values()].filter((link) => {
        if (localById.has(link.localId)) return true;
        if (appliedSourceIds.has(link.recordId) || removedIds.has(link.recordId)) {
            return false;
        }
        return true;
    });

    const favoriteById = new Map(state.favoriteStates.map((item) => [item.id, item]));
    const appliedFavoriteIds = new Set<string>();
    const sourceRecordByLocal = new Map(
        [...linkByRecord.values()].map((link) => [link.localId, link.recordId])
    );

    for (const record of pulled.filter((item) => item.kind === 'favorite')) {
        if (record.deleted) {
            const previous = favoriteById.get(record.id);
            const sourceRecordId = clean(record.data.source) ?? '';
            const link = linkByRecord.get(sourceRecordId);
            ops.push({
                op: 'delete-favorite',
                recordId: record.id,
                localSourceId: link?.localId,
                localProfileId: profileByServer.get(record.profileId)?.localId,
            });
            appliedFavoriteIds.add(record.id);
            favoriteById.delete(record.id);
            void previous;
            continue;
        }
        const items = normalizeFavoriteItems(asItems(record.data.items));
        const previous = favoriteById.get(record.id);
        if (previous && previous.rev === record.rev) continue;
        const sourceRecordId = clean(record.data.source) ?? '';
        const link = linkByRecord.get(sourceRecordId);
        const profileLink = profileByServer.get(record.profileId);
        const localProfileId = profileLink?.localId;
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
            localFp: favoriteFingerprint(items),
            keys: items.map((item) => favoriteItemKey(item)),
            items,
        });
    }

    const favoriteChanges: SyncChange[] = [];
    const pushedFavorites = new Map<string, FavoriteItem[]>();
    for (const favorite of snapshot.favorites) {
        if (!favorite.catalogLoaded) continue;
        const sourceRid = sourceRecordByLocal.get(favorite.localSourceId);
        if (!sourceRid || appliedSourceIds.has(sourceRid)) continue;
        const profileId = profileIdFor(favorite.profileLocalId, state, main.serverId);
        if (!profileId) continue;
        const id = favoriteRecordId(profileId, sourceRid);
        if (appliedFavoriteIds.has(id)) continue;
        const agreed = favoriteById.get(id);
        const unresolved = new Set(favorite.unresolvedKeys ?? []);
        const localItems = normalizeFavoriteItems(favorite.items);
        const localKeys = new Set(localItems.map((item) => favoriteItemKey(item)));
        const agreedKeys = new Set(agreed?.keys ?? []);
        const pending = [...agreedKeys].filter((key) => unresolved.has(key));
        if (
            pending.length > 0 &&
            [...localKeys].every((key) => agreedKeys.has(key)) &&
            localKeys.size < agreedKeys.size
        ) {
            continue;
        }
        const merged = [...localItems];
        const agreedItems = asItems(agreed?.items);
        for (const item of agreedItems) {
            const key = favoriteItemKey(item);
            if (unresolved.has(key) && !localKeys.has(key)) merged.push(item);
        }
        const items = normalizeFavoriteItems(merged);
        const fingerprint = favoriteFingerprint(items);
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
        const serverItems = normalizeFavoriteItems(asItems(conflict.server.data.items));
        if (latestAt(localItems) >= (conflict.server.updatedAt || latestAt(serverItems))) {
            return {
                id: conflict.id,
                profileId: conflict.server.profileId,
                kind: 'favorite',
                baseRev: conflict.server.rev,
                data: { source: conflict.server.data.source, items: localItems },
            };
        }
        const sourceRecordId = clean(conflict.server.data.source) ?? '';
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
            localFp: favoriteFingerprint(serverItems),
            keys: serverItems.map((item) => favoriteItemKey(item)),
            items: serverItems,
        });
        pushedFavorites.delete(conflict.id);
        return null;
    }, (applied) => {
        const items = pushedFavorites.get(applied.id);
        if (!items) return;
        favoriteById.set(applied.id, {
            id: applied.id,
            rev: applied.rev,
            localFp: favoriteFingerprint(items),
            keys: items.map((item) => favoriteItemKey(item)),
            items,
        });
    });

    state.favoriteStates = [...favoriteById.values()];
    return { ops, pendingCursor: cursor };
}

async function readSecret(
    dataKey: Uint8Array,
    secret: string | null
): Promise<Record<string, unknown> | null> {
    if (!secret) return {};
    try {
        return await decryptSecret(dataKey, secret);
    } catch {
        return null;
    }
}

function profileIdFor(
    localId: string,
    state: SessionData,
    mainServerId: string
): string | null {
    if (localId === DEFAULT_PROFILE) return mainServerId;
    return state.profileLinks.find((link) => link.localId === localId)?.serverId ?? null;
}

function clean(value: unknown): string | undefined {
    if (value === undefined || value === null) return undefined;
    const text = String(value);
    return text === '' ? undefined : text;
}

function asItems(value: unknown): FavoriteItem[] {
    if (!Array.isArray(value)) return [];
    return value.filter((item) => item && typeof item === 'object') as FavoriteItem[];
}

function latestAt(items: FavoriteItem[]): number {
    return items.reduce((max, item) => Math.max(max, item.at || 0), 0);
}

async function pushChanges(
    api: AccountApi,
    token: string,
    changes: SyncChange[],
    onConflict: (conflict: { id: string; server: AccountRecord | null }) => Promise<SyncChange | null>,
    onApplied: (applied: { id: string; rev: number }) => void
): Promise<void> {
    if (!changes.length) return;
    const result = await api.postSync(token, changes);
    for (const applied of result.applied) onApplied(applied);
    const retries: SyncChange[] = [];
    for (const conflict of result.conflicts) {
        const retry = await onConflict(conflict);
        if (retry) retries.push(retry);
    }
    if (!retries.length) return;
    const second = await api.postSync(token, retries);
    for (const applied of second.applied) onApplied(applied);
}
