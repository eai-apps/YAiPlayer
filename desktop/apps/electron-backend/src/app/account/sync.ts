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
import {
    SettingsOp,
    SourceReport,
    keepSourceRecords,
    pushSourceReports,
    settingsOps,
} from './source-records';

/** Diagnostic line without secrets: counts, ids and codes only. */
export type SyncLog = (line: string) => void;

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
    /** Given by the Android shell only: what it knows about its sources (SYNC_API §17). */
    reports?: SourceReport[];
    deviceName?: string;
}

export type ApplyOp =
    | SettingsOp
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
          /** Add what is missing locally; never remove or replace. */
          merge?: boolean;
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
    stats?: {
        pulledSources: number;
        pulledFavorites: number;
        skippedSources: number;
        pushed: number;
    };
}

const DEFAULT_PROFILE = 'default';

export async function runSync(
    state: SessionData,
    snapshot: SyncSnapshot,
    api: AccountApi,
    token: string,
    dataKey: Uint8Array,
    log: SyncLog = () => undefined
): Promise<SyncResult> {
    const ops: ApplyOp[] = [];
    const stats = { pulledSources: 0, pulledFavorites: 0, skippedSources: 0, pushed: 0 };
    state.pendingSources = state.pendingSources ?? {};
    let cursor = state.cursor;
    const pulled: AccountRecord[] = [];
    const pulledProfiles: Array<{
        id: string;
        name: string;
        isMain: boolean;
        shareSources?: boolean;
        rev: number;
        updatedAt: number;
        deleted: boolean;
    }> = [];
    if (state.sourceLinks.some((link) => !link.profileId)) {
        // Links written before profiles were tracked: read every record once
        // more so each source learns the profile that owns it.
        log('links without profile: full pull');
        cursor = 0;
    } else if (
        state.favoriteProfileBySource === undefined &&
        state.sourceLinks.length > 0
    ) {
        // Before 0.2.5 favorites of other viewing profiles were skipped; read
        // them all once so the TV's favorites reach this computer.
        log('favorites per profile: full pull');
        cursor = 0;
        state.favoriteProfileBySource = {};
    }
    if (state.profilePicks === undefined) {
        // Choices made before this version were skipped: read them all once.
        if (state.sourceLinks.length > 0) cursor = 0;
        state.profilePicks = {};
    }
    if (snapshot.reports && state.reportRecords === undefined) {
        // Settings chosen on the site before this version were skipped.
        if (state.sourceLinks.length > 0) cursor = 0;
        state.reportRecords = {};
    }
    let more = true;
    while (more) {
        const page = await api.getSync(token, cursor);
        pulled.push(...page.records);
        pulledProfiles.push(...page.profiles);
        cursor = page.cursor;
        more = page.more;
        if (!page.records.length && !page.profiles.length) break;
    }
    log(
        `pull cursor ${state.cursor}->${cursor}: ${pulled.length} records ` +
            `(${countKinds(pulled)}), ${pulledProfiles.length} profiles`
    );

    if (snapshot.reports) keepSourceRecords(state, pulled);

    // The source of each sub-profile, chosen on the site or a device.
    for (const record of pulled.filter((item) => (item.kind as string) === 'profile_sources')) {
        if (record.deleted) {
            delete state.profilePicks[record.profileId];
            continue;
        }
        const chosen = (record.data as { sources?: unknown } | null)?.sources;
        state.profilePicks[record.profileId] = Array.isArray(chosen)
            ? chosen.filter((id): id is string => typeof id === 'string')
            : [];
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
            shareSources: !!profile.shareSources,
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
    const mainServerId = main.serverId;
    if (
        state.activeProfileId &&
        !state.profileLinks.some((link) => link.serverId === state.activeProfileId)
    ) {
        state.activeProfileId = undefined;
    }
    /** Profile a new local source is written to: the one this computer shows. */
    const homeProfile = state.activeProfileId ?? mainServerId;
    const ownerOf = (link: SourceLink | undefined) => link?.profileId ?? mainServerId;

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
        stats.pulledSources += 1;
        const secret = await readSecret(dataKey, record.secret);
        if (secret === null) log(`source ${record.id}: secret did not open`);
        const linked = linkByRecord.get(record.id);
        if (linked) linked.profileId = record.profileId;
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
        if (!decoded) {
            stats.skippedSources += 1;
            log(
                `source ${record.id}: skipped (type ${String(record.data.type)}, ` +
                    `secret ${secret === null ? 'locked' : 'open'})`
            );
            continue;
        }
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
            state.pendingSources[record.id] = {
                fingerprint: sourceFingerprint(decoded),
                rev: record.rev,
                updatedAt: record.updatedAt,
                profileId: record.profileId,
            };
            appliedSourceIds.add(record.id);
            continue;
        }
        const fingerprint = sourceFingerprint(matched);
        const known = linkByLocal.get(matched.localId);
        if (known && known.rev === record.rev && (known.fingerprint === fingerprint || known.fresh)) {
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
                profileId: record.profileId,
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
            profileId: record.profileId,
            fresh: true,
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
        if (link && link.fingerprint === fingerprint) {
            link.fresh = false;
            continue;
        }
        if (link?.fresh) {
            // The row the account just wrote, as this app stored it. Not a user edit.
            link.fingerprint = fingerprint;
            link.fresh = false;
            continue;
        }
        const recordId = link?.recordId ?? newRecordId();
        const built = sourceRecord(source);
        const profileId = link ? ownerOf(link) : homeProfile;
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
                profileId,
            };
            linkByLocal.set(source.localId, created);
            linkByRecord.set(recordId, created);
        }
    }

    for (const link of [...linkByLocal.values()]) {
        if (localById.has(link.localId)) continue;
        if (appliedSourceIds.has(link.recordId)) continue;
        if (!link.rev) continue; // never reached the server
        changes.push({
            id: link.recordId,
            profileId: ownerOf(link),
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
                // The record stays in the profile that owns it on the server.
                profileId: conflict.server.profileId,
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
                profileId: conflict.server.profileId,
                fresh: true,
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
        const previous = linkByRecord.get(applied.id);
        const link: SourceLink = {
            recordId: applied.id,
            localId: meta.localId,
            fingerprint: meta.fingerprint,
            rev: applied.rev,
            updatedAt: meta.updatedAt,
            profileId: previous?.profileId ?? homeProfile,
        };
        stats.pushed += 1;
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

    // Every favorites record is kept (whatever profile wrote it); which one
    // a source shows is chosen below, per source.
    const touchedSources = new Set<string>();
    for (const record of pulled.filter((item) => item.kind === 'favorite')) {
        const sourceRecordId = clean(record.data.source) ?? '';
        if (record.deleted) {
            const previous = favoriteById.get(record.id);
            favoriteById.delete(record.id);
            appliedFavoriteIds.add(record.id);
            const chosen = state.favoriteProfileBySource?.[sourceRecordId];
            const sourceRid = previous?.sourceRid ?? sourceRecordId;
            if (sourceRid) touchedSources.add(sourceRid);
            if (chosen && previous?.profileId === chosen) {
                const link = linkByRecord.get(sourceRid);
                ops.push({
                    op: 'delete-favorite',
                    recordId: record.id,
                    localSourceId: link?.localId,
                    localProfileId: profileByServer.get(record.profileId)?.localId,
                });
                delete state.favoriteProfileBySource?.[sourceRid];
            }
            continue;
        }
        const items = normalizeFavoriteItems(asItems(record.data.items));
        const previous = favoriteById.get(record.id);
        if (previous && previous.rev === record.rev && previous.sourceRid) continue;
        favoriteById.set(record.id, {
            id: record.id,
            rev: record.rev,
            localFp: favoriteFingerprint(items),
            keys: items.map((item) => favoriteItemKey(item)),
            items,
            profileId: record.profileId,
            sourceRid: sourceRecordId,
        });
        if (sourceRecordId) touchedSources.add(sourceRecordId);
        appliedFavoriteIds.add(record.id);
    }

    state.favoriteProfileBySource ??= {};
    for (const sourceRid of touchedSources) {
        const link = linkByRecord.get(sourceRid);
        const candidates = [...favoriteById.values()].filter(
            (entry) => entry.sourceRid === sourceRid && entry.profileId
        );
        if (candidates.length === 0) continue;
        // A profile whose list is empty never hides another profile's
        // non-empty list (a TV's favorites arrived under its own profile
        // while this computer's active profile still held an empty record).
        const filled = candidates.filter((entry) => entry.keys.length > 0);
        const pool = filled.length > 0 ? filled : candidates;
        const pick =
            pool.find((entry) => entry.profileId === state.activeProfileId) ??
            pool.find(
                (entry) =>
                    entry.profileId === state.favoriteProfileBySource?.[sourceRid]
            ) ??
            [...pool].sort(
                (a, b) =>
                    b.keys.length - a.keys.length ||
                    Number(b.profileId === ownerOf(link)) -
                        Number(a.profileId === ownerOf(link))
            )[0];
        if (!pick?.profileId) {
            log(`favorites of source ${sourceRid}: no profile to take them from`);
            continue;
        }
        log(
            `favorites of source ${sourceRid}: took ${pick.keys.length} from profile ` +
                `${pick.profileId} (${candidates.length} candidates, linked here: ${link?.localId ? 'yes' : 'NO'})`
        );
        state.favoriteProfileBySource[sourceRid] = pick.profileId;
        stats.pulledFavorites += 1;
        ops.push({
            op: 'upsert-favorite',
            recordId: pick.id,
            sourceRecordId: sourceRid,
            localSourceId: link?.localId,
            profileServerId: pick.profileId,
            localProfileId: DEFAULT_PROFILE,
            items: asItems(pick.items) as FavoriteItem[],
            rev: pick.rev,
        });
    }

    // Favourites already agreed with the server are offered to this
    // computer again on every pass, merged into what is stored locally and
    // only where something is missing: a pass that ran before the playlist's
    // channels were loaded (or before a restart) left them waiting in memory
    // only, and the server has nothing new to say, so they never came back.
    for (const [sourceRid, profileId] of Object.entries(
        state.favoriteProfileBySource ?? {}
    )) {
        if (touchedSources.has(sourceRid)) continue;
        const link = linkByRecord.get(sourceRid);
        if (!link?.localId) continue;
        const entry = [...favoriteById.values()].find(
            (item) => item.sourceRid === sourceRid && item.profileId === profileId
        );
        if (!entry || !entry.items?.length) continue;
        ops.push({
            op: 'upsert-favorite',
            recordId: entry.id,
            sourceRecordId: sourceRid,
            localSourceId: link.localId,
            profileServerId: profileId,
            localProfileId: DEFAULT_PROFILE,
            items: asItems(entry.items) as FavoriteItem[],
            rev: entry.rev,
            merge: true,
        });
    }

    const favoriteChanges: SyncChange[] = [];
    const pushedFavorites = new Map<string, FavoriteItem[]>();
    for (const favorite of snapshot.favorites) {
        if (!favorite.catalogLoaded) {
            if (favorite.items.length > 0) {
                log(`favorites push: source ${favorite.localSourceId} skipped, channel list not loaded`);
            }
            continue;
        }
        const sourceRid = sourceRecordByLocal.get(favorite.localSourceId);
        if (!sourceRid) {
            if (favorite.items.length > 0) {
                log(
                    `favorites push: source ${favorite.localSourceId} has ${favorite.items.length} favorites ` +
                        'but is not linked to the account'
                );
            }
            continue;
        }
        if (appliedSourceIds.has(sourceRid)) continue;
        if (favorite.profileLocalId !== DEFAULT_PROFILE) continue;
        const profileId =
            state.favoriteProfileBySource?.[sourceRid] ??
            ownerOf(linkByRecord.get(sourceRid));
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
        // The profile the owner is signed into on this computer also gets the
        // list. Favorites are kept per profile, and a TV or phone looking at
        // that profile never read the record that happened to hold the
        // source's favorites first — what was added here stayed invisible
        // there.
        if (homeProfile && homeProfile !== profileId && items.length > 0) {
            const mirrorId = favoriteRecordId(homeProfile, sourceRid);
            const mirrored = favoriteById.get(mirrorId);
            if (!mirrored || mirrored.localFp !== fingerprint) {
                favoriteChanges.push({
                    id: mirrorId,
                    profileId: homeProfile,
                    kind: 'favorite',
                    baseRev: mirrored?.rev ?? 0,
                    data: { source: sourceRid, items },
                });
                pushedFavorites.set(mirrorId, items);
            }
        }
        if (agreed && agreed.localFp === fingerprint) continue;
        if (!agreed && items.length === 0) continue;
        // An empty list never replaces a non-empty one automatically: it is far
        // more often a source whose favorites were not applied here yet than
        // a user who removed every favorite, and it would wipe the TV's list.
        if (items.length === 0 && (agreed?.keys.length ?? 0) > 0) continue;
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
            profileId: conflict.server.profileId,
            sourceRid: sourceRecordId,
        });
        pushedFavorites.delete(conflict.id);
        return null;
    }, (applied) => {
        const items = pushedFavorites.get(applied.id);
        if (!items) return;
        const change = favoriteChanges.find((entry) => entry.id === applied.id);
        favoriteById.set(applied.id, {
            id: applied.id,
            rev: applied.rev,
            localFp: favoriteFingerprint(items),
            keys: items.map((item) => favoriteItemKey(item)),
            items,
            profileId: change?.profileId,
            sourceRid: clean((change?.data as { source?: unknown } | undefined)?.source) ?? undefined,
        });
    });

    state.favoriteStates = [...favoriteById.values()];
    if (snapshot.reports) {
        ops.push(...settingsOps(state, state.sourceLinks));
        try {
            stats.pushed += await pushSourceReports(
                state,
                snapshot.reports,
                state.sourceLinks,
                api,
                token,
                mainServerId,
                snapshot.deviceName ?? ''
            );
        } catch (error) {
            // The reports go again next time; the sync itself has succeeded.
            log(`source reports not sent: ${error instanceof Error ? error.name : 'error'}`);
        }
    }
    log(
        `done: ${ops.length} ops, pulled ${stats.pulledSources} sources / ` +
            `${stats.pulledFavorites} favorites, skipped ${stats.skippedSources}, pushed ${stats.pushed}`
    );
    return { ops, pendingCursor: cursor, stats };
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

function countKinds(records: AccountRecord[]): string {
    const counts = new Map<string, number>();
    for (const record of records) {
        const key = record.deleted ? `${record.kind}-deleted` : record.kind;
        counts.set(key, (counts.get(key) ?? 0) + 1);
    }
    return [...counts].map(([kind, n]) => `${kind} ${n}`).join(', ') || 'none';
}

export function profileIdFor(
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
