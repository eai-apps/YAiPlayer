import {
    isM3uRecentlyViewedItem,
    Playlist,
} from '@iptvnator/shared/interfaces';
import { KitChannel, KitRow, KitState, KitXtreamEntry } from './kit-types';
import { readPendingFavorites } from './kit-pending';

/** A record of the SQLite catalog, as much of it as Kit reads. */
export interface KitCatalogRow {
    xtream_id: number;
    type: string;
    title?: string;
    name?: string;
    poster_url?: string | null;
    viewed_at?: string;
}

export interface KitSources {
    favorites(playlist: Playlist): Promise<unknown[]>;
    recents(playlist: Playlist): Promise<unknown[]>;
    full(id: string): Promise<Playlist | null>;
    xtreamFavorites(id: string): Promise<KitCatalogRow[]>;
    xtreamRecents(id: string): Promise<KitCatalogRow[]>;
}

const isXtream = (one: Playlist) =>
    Boolean(one.serverUrl && one.username && one.password && !one.macAddress);
const isStalker = (one: Playlist) => Boolean(one.macAddress && one.portalUrl);

/** Only the channels named in favourites or history cross over, not the list. */
function channelsOf(
    playlist: Playlist | null,
    wanted: Set<string>
): KitChannel[] {
    const items = (playlist?.playlist?.items ?? []) as KitChannel[];
    return items
        .filter((channel) => wanted.has(channel.url))
        .map((channel) => ({
            url: channel.url,
            name: channel.name ?? '',
            group: { title: channel.group?.title ?? '' },
            tvg: {
                id: channel.tvg?.id ?? '',
                name: channel.tvg?.name ?? '',
                logo: channel.tvg?.logo ?? '',
            },
        }));
}

const catalog = (rows: KitCatalogRow[]) =>
    rows.filter((row) => row.type === 'live' || row.type === 'movie');

const named = (row: KitCatalogRow): KitXtreamEntry => ({
    xtream_id: row.xtream_id,
    type: row.type as KitXtreamEntry['type'],
    title: row.title ?? row.name ?? '',
    poster_url: row.poster_url ?? '',
});

/** One source failing to read leaves the others, and itself without extras. */
const settled = <T>(read: Promise<T[]>): Promise<T[]> =>
    read.catch(() => [] as T[]);

export async function buildKitState(
    playlists: Playlist[],
    lang: string,
    sources: KitSources
): Promise<KitState> {
    const state: KitState = {
        lang,
        rows: [],
        xtreamFavorites: {},
        xtreamRecents: {},
        xtreamItems: {},
    };
    for (const meta of playlists) {
        const stalker = isStalker(meta);
        const xtream = !stalker && isXtream(meta);
        const row: KitRow = {
            _id: meta._id,
            title: meta.title ?? '',
            userAgent: meta.userAgent,
            epgUrls: meta.epgUrls,
            macAddress: meta.macAddress,
            portalUrl: meta.portalUrl,
            serverUrl: meta.serverUrl,
            username: meta.username,
            password: meta.password,
            url: meta.url,
            fromFile: !stalker && !xtream && !meta.url,
            lastUsage: meta.lastUsage,
            favorites: [],
            recentlyViewed: [],
            playlist: { items: [] },
        };
        if (xtream) {
            const starred = catalog(
                await settled(sources.xtreamFavorites(meta._id))
            );
            const seen = catalog(
                await settled(sources.xtreamRecents(meta._id))
            );
            const pending = readPendingFavorites(meta._id);
            state.xtreamFavorites[meta._id] = [
                ...starred.map((one) => `${one.type}:${one.xtream_id}`),
                ...pending.map((one) => `${one.type}:${one.xtream_id}`),
            ];
            state.xtreamRecents[meta._id] = seen.map((one) => ({
                id: `${one.type}:${one.xtream_id}`,
                viewedAt: one.viewed_at ?? '',
            }));
            state.xtreamItems[meta._id] = [
                ...starred.map(named),
                ...seen.map(named),
                ...pending,
            ];
        } else {
            row.favorites = await settled(sources.favorites(meta));
            row.recentlyViewed = await settled(sources.recents(meta));
            if (!stalker) {
                const wanted = new Set<string>();
                for (const entry of row.favorites) {
                    if (typeof entry === 'string') wanted.add(entry);
                }
                for (const entry of row.recentlyViewed) {
                    if (isM3uRecentlyViewedItem(entry)) wanted.add(entry.url);
                }
                if (wanted.size) {
                    const full = await sources.full(meta._id).catch(() => null);
                    row.playlist.items = channelsOf(full, wanted);
                }
            }
        }
        state.rows.push(row);
    }
    return state;
}
