import { Injectable, Injector, inject } from '@angular/core';
import { Store } from '@ngrx/store';
import { PlaylistActions } from '@iptvnator/m3u-state';
import { selectAllPlaylistsMeta, visibleForAccount } from '@iptvnator/m3u-state';
import {
    DatabaseService,
    PlaylistDeleteActionService,
    PlaylistsService,
    onYaiAccountTouch,
    saveSourceRefreshSettings,
    yaiEpgBridge,
    yaiAccountBridge,
} from '@iptvnator/services';
import type {
    Playlist,
    PlaylistMeta,
    PlaylistMetaUpdate,
    StalkerPortalItem,
    XtreamBackupFavoriteItem,
} from '@iptvnator/shared/interfaces';
import { ProfilesRuntime } from '@iptvnator/workspace/runtime/data-access';
import { firstValueFrom } from 'rxjs';
import { YaiAccountState } from './yai-account-state.service';
import { YaiSourceMaterializer, accountLog } from './yai-source-materializer';
import { IN_NAVI, YaiSourceReports, type SourceStats } from './yai-source-reports';

interface LocalSource {
    localId: string;
    type: 'm3u' | 'xtream' | 'stalker';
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

interface FavoriteItem {
    t: 'LIVE' | 'MOVIE' | 'SERIES' | 'EPISODE';
    rid?: string;
    name?: string;
    srid?: string;
    sname?: string;
    season?: number;
    ep?: number;
    at: number;
}

type ApplyOp = {
    op: string;
    recordId?: string;
    localId?: string;
    source?: LocalSource;
    secrets?: boolean;
    sourceRecordId?: string;
    localSourceId?: string;
    profileServerId?: string;
    localProfileId?: string;
    items?: FavoriteItem[];
    serverId?: string;
    name?: string;
    isMain?: boolean;
    playlistRefresh?: string;
    epgRefresh?: string;
    rev?: number;
};

const FIVE_SECONDS = 5_000;
const SIX_HOURS = 6 * 60 * 60 * 1000;

@Injectable({ providedIn: 'root' })
export class YaiAccountSyncService {
    private readonly injector = inject(Injector);
    private readonly store = inject(Store);
    private started = false;
    private timer: ReturnType<typeof setTimeout> | undefined;
    private interval: ReturnType<typeof setInterval> | undefined;
    private pending = new Map<string, FavoriteItem[]>();
    private running: Promise<void> | null = null;
    private readonly materializer = inject(YaiSourceMaterializer);
    private readonly account = inject(YaiAccountState);
    private readonly reports = inject(YaiSourceReports);

    start(): void {
        if (this.started || !yaiAccountBridge()) return;
        this.started = true;
        // Only a real change of the source list syncs: portals rewrite their
        // session metadata all the time, which used to sync every few seconds.
        let lastSourcesKey = '';
        this.store.select(selectAllPlaylistsMeta).subscribe((playlists) => {
            const key = playlists
                .map((playlist) =>
                    [
                        playlist._id,
                        playlist.title,
                        playlist.url,
                        playlist.portalUrl,
                        playlist.macAddress,
                        playlist.serverUrl,
                        playlist.username,
                        // Navi reports a refreshed catalogue to the cabinet.
                        IN_NAVI ? playlist.updateDate : '',
                    ].join('|')
                )
                .sort()
                .join('\n');
            if (key === lastSourcesKey) return;
            lastSourcesKey = key;
            this.schedule();
        });
        onYaiAccountTouch(() => this.schedule());
        this.interval = setInterval(() => void this.sync(), SIX_HOURS);
        if (IN_NAVI) {
            yaiEpgBridge()?.onEpgProgress?.((progress) => {
                if (progress.status === 'complete') this.schedule();
            });
        }
        void this.sync();
    }

    /** Another profile was chosen: read its source now. */
    profileChanged(): void {
        if (IN_NAVI && this.started) this.schedule();
    }

    /** Settings → Account: «Синхронизировать сейчас». */
    syncNow(): Promise<void> {
        return this.sync();
    }

    /** Settings → Account: «Загрузить всё заново» (nothing local is deleted). */
    async reloadAll(): Promise<void> {
        const bridge = yaiAccountBridge();
        if (typeof bridge !== 'function') return;
        await bridge({ cmd: 'resetSync' });
        await this.sync();
    }

    private schedule(): void {
        if (this.timer) clearTimeout(this.timer);
        this.timer = setTimeout(() => void this.sync(), FIVE_SECONDS);
    }

    private sync(): Promise<void> {
        // One at a time: a second run while the first is still applying would
        // read a half-applied snapshot.
        if (!this.running) {
            this.running = this.runOnce().finally(() => {
                this.running = null;
            });
        }
        return this.running;
    }

    private async runOnce(): Promise<void> {
        const bridge = yaiAccountBridge();
        if (typeof bridge !== 'function') return;
        const status = await bridge({ cmd: 'status' });
        this.account.apply(status);
        if (status.phase !== 'signedIn') return;
        const snapshot = await this.snapshot();
        const result = await bridge({ cmd: 'sync', snapshot });
        if (result.error || !result.ops) {
            accountLog(`sync error: ${result.error?.code ?? 'no ops'}`);
            this.account.apply(await bridge({ cmd: 'status' }));
            return;
        }
        const sourceLinks: { recordId: string; localId: string }[] = [];
        const profileLinks: { serverId: string; localId: string }[] = [];
        const created = new Map<string, string>();
        const settingsRevs: Record<string, number> = {};
        let failed = 0;
        for (const op of result.ops as ApplyOp[]) {
            if (op.op === 'upsert-favorite' && !op.localSourceId && op.sourceRecordId) {
                op.localSourceId = created.get(op.sourceRecordId);
            }
            try {
                const linked = await this.apply(op);
                if (linked === false) failed += 1;
                if (linked && linked.source) {
                    sourceLinks.push(linked.source);
                    created.set(linked.source.recordId, linked.source.localId);
                }
                if (linked && linked.profile) profileLinks.push(linked.profile);
                if (op.op === 'source-settings' && op.localId && op.recordId) {
                    saveSourceRefreshSettings(op.localId, {
                        playlist: op.playlistRefresh,
                        epg: op.epgRefresh,
                    });
                    settingsRevs[op.recordId] = op.rev ?? 0;
                }
            } catch (error) {
                failed += 1;
                accountLog(`apply ${op.op} failed: ${error instanceof Error ? error.name : 'error'}`);
            }
        }
        if (created.size) this.store.dispatch(PlaylistActions.loadPlaylists());
        // The cursor moves only when every change landed; otherwise the next
        // run reads the same records again (already linked ones are skipped).
        await bridge({
            cmd: 'ack',
            cursor: failed ? undefined : result.pendingCursor,
            sourceLinks,
            profileLinks,
            ...(IN_NAVI ? { settingsRevs } : {}),
        });
        const after = await bridge({ cmd: 'status' });
        this.account.apply(after);
        const metas = await firstValueFrom(
            this.injector.get(PlaylistsService).getAllPlaylists()
        ).catch(() => [] as PlaylistMeta[]);
        let linked = new Set(Object.keys(after.sourceProfiles ?? {}));
        if (IN_NAVI) {
            // Only the chosen profile's source is downloaded.
            const visible = new Set(this.visible(metas as PlaylistMeta[]).map((meta) => meta._id));
            linked = new Set([...linked].filter((id) => visible.has(id)));
        }
        // New sources get their cabinet settings and report on the next run.
        if (created.size && IN_NAVI) this.schedule();
        if (await this.materializer.repair(metas, linked)) {
            this.store.dispatch(PlaylistActions.loadPlaylists());
        }
    }

    private visible(metas: PlaylistMeta[]): PlaylistMeta[] {
        const status = this.account.status();
        const active = status?.profiles?.find((profile) => profile.id === status.activeProfileId);
        const main = status?.profiles?.find((profile) => profile.isMain);
        if (!status || !active || (status.profiles?.length ?? 0) < 2) return metas;
        return visibleForAccount(metas, {
            activeProfileId: active.id,
            sharedProfileId:
                !active.isMain && active.shareSources && !active.sharedSources ? main?.id : undefined,
            sharedSources: active.sharedSources,
            sourceProfiles: status.sourceProfiles ?? {},
        });
    }

    private async snapshot() {
        const playlists = this.injector.get(PlaylistsService);
        const database = this.injector.get(DatabaseService);
        const metas = await firstValueFrom(playlists.getAllPlaylists());
        const sources: LocalSource[] = [];
        const favorites: unknown[] = [];
        const reports: SourceStats[] = [];
        for (const meta of metas) {
            const source = classify(meta);
            if (!source) continue;
            sources.push(source);
            const full = (await firstValueFrom(playlists.getPlaylist(meta._id)).catch(
                () => meta
            )) as Playlist;
            favorites.push(
                ...(await this.favoritesOf(source, full, database))
            );
            if (IN_NAVI) {
                try {
                    reports.push(await this.reports.collect(full));
                } catch {
                    accountLog(`report of ${source.localId} skipped`);
                }
            }
        }
        let profilesReady = false;
        let profiles: { localId: string; name: string; isMain: boolean }[] = [
            { localId: 'default', name: 'Default', isMain: true },
        ];
        try {
            const runtime = this.injector.get(ProfilesRuntime);
            profilesReady = runtime.state() === 'ready';
            if (profilesReady) {
                profiles = (runtime.list()?.profiles ?? []).map((profile) => ({
                    localId: profile.id,
                    name: profile.name,
                    isMain: profile.id === 'default',
                }));
                if (!profiles.some((profile) => profile.isMain)) {
                    profiles.unshift({
                        localId: 'default',
                        name: 'Default',
                        isMain: true,
                    });
                }
            }
        } catch {
            profilesReady = false;
        }
        return {
            sources,
            favorites,
            profiles,
            profilesReady,
            ...(IN_NAVI ? { reports, deviceName: deviceName() } : {}),
        };
    }

    private async favoritesOf(
        source: LocalSource,
        playlist: Playlist,
        database: DatabaseService
    ) {
        if (source.type === 'xtream') {
            const rows = await database.getFavorites(source.localId).catch(() => []);
            const items: FavoriteItem[] = rows
                .filter((row) => row.type === 'live' || row.type === 'movie' || row.type === 'series')
                .map((row) => ({
                    t: row.type === 'live' ? 'LIVE' : row.type === 'movie' ? 'MOVIE' : 'SERIES',
                    rid: String(row.xtream_id),
                    name: row.title,
                    at: Date.parse(row.added_at || '') || source.updatedAt,
                }));
            const unresolved = (this.pending.get(source.localId) ?? []).map(keyOf);
            return [
                {
                    localSourceId: source.localId,
                    profileLocalId: 'default',
                    items,
                    catalogLoaded: true,
                    unresolvedKeys: unresolved,
                },
            ];
        }
        const channels = (playlist.playlist?.items ?? []) as M3uChannelLike[];
        if (source.type === 'm3u') {
            const loaded = channels.length > 0;
            const urls = new Set(
                (playlist.favorites ?? []).filter((item): item is string => typeof item === 'string')
            );
            const items: FavoriteItem[] = [];
            const keys = m3uStableKeys(channels);
            for (const [index, channel] of channels.entries()) {
                if (!channel.url || !urls.has(channel.url)) continue;
                // The same key the Android apps give a playlist channel, so
                // favorites meet across devices (not the playlist's tvg-id).
                const rid = keys[index];
                items.push({
                    t: 'LIVE',
                    rid,
                    name: channel.name || channel.url,
                    at: source.updatedAt,
                });
            }
            return [
                {
                    localSourceId: source.localId,
                    profileLocalId: 'default',
                    items,
                    catalogLoaded: loaded,
                    unresolvedKeys: (this.pending.get(source.localId) ?? []).map(keyOf),
                },
            ];
        }
        const items: FavoriteItem[] = (playlist.favorites ?? [])
            .filter((item): item is StalkerPortalItem => typeof item === 'object' && item !== null)
            .map((item) => ({
                t: stalkerType(item.favoriteContentType),
                rid: String(item.id ?? item.stream_id ?? item.movie_id ?? item.series_id ?? ''),
                name: item.name || item.title || item.o_name || '',
                at: source.updatedAt,
            }))
            .filter((item) => item.rid || item.name);
        return [
            {
                localSourceId: source.localId,
                profileLocalId: 'default',
                items,
                catalogLoaded: true,
                unresolvedKeys: (this.pending.get(source.localId) ?? []).map(keyOf),
            },
        ];
    }

    private async apply(op: ApplyOp): Promise<{
        source?: { recordId: string; localId: string };
        profile?: { serverId: string; localId: string };
    } | void | false> {
        const playlists = this.injector.get(PlaylistsService);
        if (op.op === 'upsert-source' && op.source && op.recordId) {
            const localId = op.localId || crypto.randomUUID();
            const existing = (
                op.localId
                    ? await firstValueFrom(playlists.getPlaylist(op.localId)).catch(() => null)
                    : null
            ) as Playlist | null;
            if (!existing) {
                // Stored without opening it: a sync must not switch the screen.
                const stored = await this.materializer.create(
                    playlistFromSource(op.source, localId),
                    !IN_NAVI
                );
                if (!stored) return false;
            } else {
                const fields = fieldsFromSource(op.source, existing, op.secrets !== false);
                const connectionChanged =
                    op.source.type === 'stalker' &&
                    (existing.macAddress !== fields.macAddress ||
                        !sameHost(existing.portalUrl, op.source.url));
                if (op.source.type === 'stalker' && !connectionChanged) {
                    // Keep the probed endpoint this computer already uses.
                    delete fields.portalUrl;
                }
                this.store.dispatch(
                    PlaylistActions.updatePlaylistMeta({
                        playlist: { ...existing, ...fields } as PlaylistMetaUpdate,
                    })
                );
                if (connectionChanged) {
                    setTimeout(() => void this.materializer.reprobe(existing._id), 1500);
                }
            }
            return op.localId ? undefined : { source: { recordId: op.recordId, localId } };
        }
        if (op.op === 'delete-source' && op.localId) {
            const existing = (await firstValueFrom(
                playlists.getPlaylist(op.localId)
            ).catch(() => null)) as Playlist | null;
            if (existing) {
                const deleter = this.injector.get(PlaylistDeleteActionService);
                await deleter.deletePlaylist(existing);
                this.store.dispatch(
                    PlaylistActions.playlistRemovalCommitted({ playlistId: op.localId })
                );
            }
            return;
        }
        if (op.op === 'upsert-favorite' && op.items && op.localSourceId) {
            await this.applyFavorites(
                op.localSourceId,
                op.items,
                op.recordId,
                (op as { merge?: boolean }).merge === true
            );
        }
        if (op.op === 'ensure-profile' && op.serverId && op.isMain === false && !op.localId) {
            try {
                const runtime = this.injector.get(ProfilesRuntime);
                if (runtime.state() !== 'ready') return;
                const created = await runtime.client().create({ name: op.name || 'Profile' });
                if (created.ok) {
                    return {
                        profile: { serverId: op.serverId, localId: created.value.id },
                    };
                }
            } catch {
                return;
            }
        }
    }

    private async applyFavorites(
        localId: string,
        items: FavoriteItem[],
        recordId?: string,
        merge = false
    ): Promise<void> {
        const playlists = this.injector.get(PlaylistsService);
        const playlist = (await firstValueFrom(playlists.getPlaylist(localId)).catch(
            () => null
        )) as Playlist | null;
        if (!playlist) {
            if (recordId) this.pending.set(recordId, items);
            return;
        }
        const source = classify(playlist);
        if (!source) return;
        if (source.type === 'xtream') {
            const database = this.injector.get(DatabaseService);
            const episodes = items.filter((item) => item.t === 'EPISODE');
            const ready = items.filter((item) => item.t !== 'EPISODE' && item.rid);
            const haveXtream = merge
                ? new Set(
                      (await database.getFavorites(localId).catch(() => [])).map(
                          (row) => `${row.type}:${row.xtream_id}`
                      )
                  )
                : null;
            const wanted = haveXtream
                ? ready.filter(
                      (item) =>
                          !haveXtream.has(
                              `${item.t === 'MOVIE' ? 'movie' : item.t === 'SERIES' ? 'series' : 'live'}:${item.rid}`
                          )
                  )
                : ready;
            const snapshots: XtreamBackupFavoriteItem[] = wanted.map((item) => ({
                contentType: item.t === 'MOVIE' ? 'movie' : item.t === 'SERIES' ? 'series' : 'live',
                xtreamId: Number(item.rid),
                addedAt: new Date(item.at || Date.now()).toISOString(),
                snapshot: { title: item.name || String(item.rid) },
            }));
            if (snapshots.length) {
                await database.restoreXtreamFavoriteSnapshots(localId, snapshots);
            }
            if (merge) return;
            const current = await database.getFavorites(localId);
            const keep = new Set(ready.map((item) => item.rid));
            for (const row of current) {
                if (row.id != null && !keep.has(String(row.xtream_id))) {
                    await database.removeFromFavorites(row.id, localId);
                }
            }
            this.pending.set(localId, episodes);
            return;
        }
        if (source.type === 'm3u') {
            const channels = (playlist.playlist?.items ?? []) as M3uChannelLike[];
            if (!channels.length) {
                this.pending.set(localId, items);
                return;
            }
            const urls: string[] = [];
            const unresolved: FavoriteItem[] = [];
            const keys = m3uStableKeys(channels);
            for (const item of items) {
                const byKey = item.rid ? keys.indexOf(item.rid) : -1;
                const channel =
                    byKey >= 0
                        ? channels[byKey]
                        : channels.find(
                              (entry) =>
                                  (item.rid && entry.tvg?.id === item.rid) ||
                                  (item.name && entry.name === item.name)
                          );
                if (channel?.url) urls.push(channel.url);
                else unresolved.push(item);
            }
            this.pending.set(localId, unresolved);
            if (merge) {
                const have = new Set(
                    (playlist.favorites ?? []).filter(
                        (entry): entry is string => typeof entry === 'string'
                    )
                );
                const missing = urls.filter((url) => !have.has(url));
                if (missing.length === 0) return;
                urls.length = 0;
                urls.push(...have, ...missing);
            }
            this.store.dispatch(
                PlaylistActions.updatePlaylistMeta({
                    playlist: { ...playlist, favorites: urls } as PlaylistMetaUpdate,
                })
            );
            return;
        }
        const portalItems: StalkerPortalItem[] = items
            .filter((item) => item.t !== 'EPISODE')
            .map((item) => ({
                id: item.rid,
                name: item.name,
                favoriteContentType:
                    item.t === 'MOVIE' ? 'vod' : item.t === 'SERIES' ? 'series' : 'itv',
            }));
        this.pending.set(
            localId,
            items.filter((item) => item.t === 'EPISODE')
        );
        let nextItems: unknown[] = portalItems;
        if (merge) {
            const existing = (playlist.favorites ?? []) as unknown[];
            const haveIds = new Set(
                existing
                    .filter((entry): entry is StalkerPortalItem => typeof entry === 'object' && entry !== null)
                    .map((entry) => String(entry.id ?? entry.stream_id ?? entry.movie_id ?? entry.series_id ?? ''))
            );
            const missing = portalItems.filter((entry) => !haveIds.has(String(entry.id)));
            if (missing.length === 0) return;
            nextItems = [...existing, ...missing];
        }
        this.store.dispatch(
            PlaylistActions.updatePlaylistMeta({
                playlist: { ...playlist, favorites: nextItems } as PlaylistMetaUpdate,
            })
        );
    }
}

/** «KM6», «Chromecast»: the model from the WebView's user agent. */
function deviceName(): string {
    const model = /Android [^;)]*;\s*([^;)]+?)(?: Build|[;)])/.exec(navigator.userAgent)?.[1];
    return model && model !== 'K' ? model.trim() : 'Android';
}

function classify(meta: PlaylistMeta): LocalSource | null {
    const updatedAt = meta.updateDate || Date.parse(meta.importDate || '') || Date.now();
    if (meta.serverUrl && meta.username) {
        return {
            localId: meta._id,
            type: 'xtream',
            name: meta.title,
            url: meta.serverUrl,
            username: meta.username,
            password: meta.password,
            epgUrl: meta.manualEpgUrls?.[0],
            updatedAt,
        };
    }
    if (meta.portalUrl || meta.macAddress) {
        return {
            localId: meta._id,
            type: 'stalker',
            name: meta.title,
            url: meta.portalUrl || '',
            mac: meta.macAddress,
            serial: meta.stalkerSerialNumber,
            deviceId: meta.stalkerDeviceId1,
            deviceId2: meta.stalkerDeviceId2,
            signature: meta.stalkerSignature1,
            username: meta.username,
            password: meta.password,
            updatedAt,
        };
    }
    if (meta.url) {
        return {
            localId: meta._id,
            type: 'm3u',
            name: meta.title,
            url: meta.url,
            epgUrl: meta.manualEpgUrls?.[0],
            updatedAt,
        };
    }
    return null;
}

function fieldsFromSource(source: LocalSource, current: Playlist, secrets: boolean): Partial<Playlist> {
    const next: Partial<Playlist> = { title: source.name, updateDate: source.updatedAt };
    if (source.epgUrl) next.manualEpgUrls = [source.epgUrl];
    if (source.type === 'm3u' && source.url) next.url = source.url;
    if (source.type === 'xtream') {
        next.serverUrl = source.url;
        if (secrets) {
            next.username = source.username;
            next.password = source.password;
        }
    }
    if (source.type === 'stalker') {
        next.portalUrl = source.url;
        if (secrets) {
            next.macAddress = source.mac;
            next.stalkerSerialNumber = source.serial;
            next.stalkerDeviceId1 = source.deviceId;
            next.stalkerDeviceId2 = source.deviceId2;
            next.stalkerSignature1 = source.signature;
            next.username = source.username;
            next.password = source.password;
        }
    }
    void current;
    return next;
}

function playlistFromSource(source: LocalSource, localId: string): Playlist {
    const now = new Date(source.updatedAt || Date.now()).toISOString();
    return {
        _id: localId,
        title: source.name,
        importDate: now,
        lastUsage: now,
        count: 0,
        autoRefresh: false,
        updateDate: source.updatedAt,
        url: source.type === 'm3u' ? source.url : undefined,
        serverUrl: source.type === 'xtream' ? source.url : undefined,
        portalUrl: source.type === 'stalker' ? source.url : undefined,
        username: source.username,
        password: source.password,
        macAddress: source.mac,
        stalkerSerialNumber: source.serial,
        stalkerDeviceId1: source.deviceId,
        stalkerDeviceId2: source.deviceId2,
        stalkerSignature1: source.signature,
        manualEpgUrls: source.epgUrl ? [source.epgUrl] : undefined,
    };
}

function sameHost(a: string | undefined, b: string | undefined): boolean {
    const host = (value: string | undefined) => {
        try {
            const url = new URL(/^[a-z]+:\/\//i.test(value ?? '') ? value! : `http://${value}`);
            return `${url.hostname.toLowerCase()}:${url.port}`;
        } catch {
            return (value ?? '').toLowerCase();
        }
    };
    return host(a) === host(b);
}

function stalkerType(value: StalkerPortalItem['favoriteContentType']): FavoriteItem['t'] {
    if (value === 'vod') return 'MOVIE';
    if (value === 'series') return 'SERIES';
    return 'LIVE';
}

interface M3uChannelLike {
    url?: string;
    name?: string;
    tvg?: { id?: string };
    group?: { title?: string };
}

/** Android's stable channel key: `name<U+0001>group`, `#n` for repeated pairs. */
function m3uStableKeys(channels: readonly M3uChannelLike[]): string[] {
    const counters = new Map<string, number>();
    return channels.map((channel) => {
        const base = `${channel.name ?? ''}\u0001${channel.group?.title ?? ''}`;
        const n = (counters.get(base) ?? 0) + 1;
        counters.set(base, n);
        return n === 1 ? base : `${base}\u0001#${n}`;
    });
}

function keyOf(item: FavoriteItem): string {
    return ['t', 'rid', 'name', 'srid', 'sname', 'season', 'ep']
        .map((key) => {
            const value = (item as unknown as Record<string, unknown>)[key];
            return value === undefined || value === null ? '' : String(value);
        })
        .join('\u0001');
}
