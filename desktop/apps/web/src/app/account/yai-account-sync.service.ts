import { Injectable, Injector, inject } from '@angular/core';
import { Store } from '@ngrx/store';
import { PlaylistActions } from '@iptvnator/m3u-state';
import { selectAllPlaylistsMeta } from '@iptvnator/m3u-state';
import {
    DatabaseService,
    PlaylistDeleteActionService,
    PlaylistsService,
    onYaiAccountTouch,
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

    start(): void {
        if (this.started || typeof window.electron?.yaiAccount !== 'function') return;
        this.started = true;
        this.store.select(selectAllPlaylistsMeta).subscribe(() => this.schedule());
        onYaiAccountTouch(() => this.schedule());
        this.interval = setInterval(() => void this.sync(), SIX_HOURS);
        void this.sync();
    }

    private schedule(): void {
        if (this.timer) clearTimeout(this.timer);
        this.timer = setTimeout(() => void this.sync(), FIVE_SECONDS);
    }

    private async sync(): Promise<void> {
        const bridge = window.electron?.yaiAccount;
        if (typeof bridge !== 'function') return;
        const status = await bridge({ cmd: 'status' });
        if (status.phase !== 'signedIn') return;
        const snapshot = await this.snapshot();
        const result = await bridge({ cmd: 'sync', snapshot });
        if (result.error || !result.ops) return;
        const sourceLinks: { recordId: string; localId: string }[] = [];
        const profileLinks: { serverId: string; localId: string }[] = [];
        for (const op of result.ops as ApplyOp[]) {
            const linked = await this.apply(op);
            if (linked?.source) sourceLinks.push(linked.source);
            if (linked?.profile) profileLinks.push(linked.profile);
        }
        await bridge({
            cmd: 'ack',
            cursor: result.pendingCursor,
            sourceLinks,
            profileLinks,
        });
    }

    private async snapshot() {
        const playlists = this.injector.get(PlaylistsService);
        const database = this.injector.get(DatabaseService);
        const metas = await firstValueFrom(playlists.getAllPlaylists());
        const sources: LocalSource[] = [];
        const favorites: unknown[] = [];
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
        return { sources, favorites, profiles, profilesReady };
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
        const channels = (playlist.playlist?.items ?? []) as {
            url?: string;
            name?: string;
            tvg?: { id?: string };
        }[];
        if (source.type === 'm3u') {
            const loaded = channels.length > 0;
            const urls = new Set(
                (playlist.favorites ?? []).filter((item): item is string => typeof item === 'string')
            );
            const items: FavoriteItem[] = [];
            for (const channel of channels) {
                if (!channel.url || !urls.has(channel.url)) continue;
                const rid = channel.tvg?.id || undefined;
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
    } | void> {
        const playlists = this.injector.get(PlaylistsService);
        if (op.op === 'upsert-source' && op.source && op.recordId) {
            const localId = op.localId || crypto.randomUUID();
            const existing = (
                op.localId
                    ? await firstValueFrom(playlists.getPlaylist(op.localId)).catch(() => null)
                    : null
            ) as Playlist | null;
            if (!existing) {
                this.store.dispatch(
                    PlaylistActions.addPlaylist({
                        playlist: playlistFromSource(op.source, localId),
                    })
                );
            } else {
                this.store.dispatch(
                    PlaylistActions.updatePlaylistMeta({
                        playlist: {
                            ...existing,
                            ...fieldsFromSource(op.source, existing, op.secrets !== false),
                        } as PlaylistMetaUpdate,
                    })
                );
            }
            if (op.items) {
                /* favorites arrive as their own op */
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
            await this.applyFavorites(op.localSourceId, op.items, op.recordId);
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
        recordId?: string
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
            const snapshots: XtreamBackupFavoriteItem[] = ready.map((item) => ({
                contentType: item.t === 'MOVIE' ? 'movie' : item.t === 'SERIES' ? 'series' : 'live',
                xtreamId: Number(item.rid),
                addedAt: new Date(item.at || Date.now()).toISOString(),
                snapshot: { title: item.name || String(item.rid) },
            }));
            if (snapshots.length) {
                await database.restoreXtreamFavoriteSnapshots(localId, snapshots);
            }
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
            const channels = (playlist.playlist?.items ?? []) as {
                url?: string;
                name?: string;
                tvg?: { id?: string };
            }[];
            if (!channels.length) {
                this.pending.set(localId, items);
                return;
            }
            const urls: string[] = [];
            const unresolved: FavoriteItem[] = [];
            for (const item of items) {
                const channel = channels.find(
                    (entry) =>
                        (item.rid && entry.tvg?.id === item.rid) ||
                        (!item.rid && entry.name === item.name)
                );
                if (channel?.url) urls.push(channel.url);
                else unresolved.push(item);
            }
            this.pending.set(localId, unresolved);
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
        this.store.dispatch(
            PlaylistActions.updatePlaylistMeta({
                playlist: { ...playlist, favorites: portalItems } as PlaylistMetaUpdate,
            })
        );
    }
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

function stalkerType(value: StalkerPortalItem['favoriteContentType']): FavoriteItem['t'] {
    if (value === 'vod') return 'MOVIE';
    if (value === 'series') return 'SERIES';
    return 'LIVE';
}

function keyOf(item: FavoriteItem): string {
    return ['t', 'rid', 'name', 'srid', 'sname', 'season', 'ep']
        .map((key) => {
            const value = (item as unknown as Record<string, unknown>)[key];
            return value === undefined || value === null ? '' : String(value);
        })
        .join('\u0001');
}
