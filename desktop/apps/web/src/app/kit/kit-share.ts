import {
    M3uRecentlyViewedItem,
    Playlist,
    PortalFavoriteItem,
    StalkerPortalItem,
} from '@iptvnator/shared/interfaces';
import { readPendingFavorites, writePendingFavorites } from './kit-pending';
import { KitItem } from './kit-types';

export interface KitTargets {
    m3uFavorite(id: string, add: boolean, url: string): Promise<unknown>;
    m3uRecent(id: string, item: M3uRecentlyViewedItem): Promise<unknown>;
    portalFavorite(id: string, item: PortalFavoriteItem): Promise<unknown>;
    portalUnfavorite(id: string, itemId: string): Promise<unknown>;
    portalRecent(
        id: string,
        item: StalkerPortalItem & { id: string; title: string }
    ): Promise<unknown>;
    forgetRecent(id: string, identity: string): Promise<unknown>;
    /** The catalog's own id of an Xtream item; null when it is not imported. */
    contentId(
        id: string,
        xtreamId: number,
        type: 'live' | 'movie'
    ): Promise<number | null>;
    catalogFavorite(
        id: string,
        content: number,
        add: boolean
    ): Promise<unknown>;
    catalogRecent(id: string, content: number, add: boolean): Promise<unknown>;
}

const entryOf = (item: KitItem) => ({
    id: item.id,
    name: item.n,
    o_name: item.n,
    title: item.n,
    cmd: item.cmd ?? '',
    logo: item.logo ?? '',
    category_id: item.k === 0 ? 'itv' : 'vod',
    added_at: item.watchedAt || Date.now(),
});

async function applyXtream(
    targets: KitTargets,
    id: string,
    list: 'favorites' | 'recents',
    added: KitItem[],
    removed: KitItem[]
) {
    const typeOf = (item: KitItem) =>
        (item.k === 0 ? 'live' : 'movie') as 'live' | 'movie';
    for (const [items, add] of [
        [removed, false],
        [added, true],
    ] as const) {
        for (const item of items) {
            const xtreamId = Number(item.id);
            const type = typeOf(item);
            const content = await targets.contentId(id, xtreamId, type);
            if (content !== null) {
                if (list === 'favorites')
                    await targets.catalogFavorite(id, content, add);
                else await targets.catalogRecent(id, content, add);
            }
            if (list !== 'favorites') continue;
            const others = readPendingFavorites(id).filter(
                (one) => one.xtream_id !== xtreamId || one.type !== type
            );
            writePendingFavorites(
                id,
                add && content === null
                    ? [
                          ...others,
                          {
                              xtream_id: xtreamId,
                              type,
                              title: item.n,
                              poster_url: item.logo ?? '',
                          },
                      ]
                    : others
            );
        }
    }
}

/** What was starred or watched in Kit, written where the classic theme reads. */
export async function applyKitShare(
    targets: KitTargets,
    playlist: Playlist,
    list: 'favorites' | 'recents',
    added: KitItem[],
    removed: KitItem[]
): Promise<void> {
    const id = playlist._id;
    // Oldest first, so the newest watched ends on top.
    const newest = [...added].sort(
        (a, b) => (a.watchedAt || 0) - (b.watchedAt || 0)
    );
    if (playlist.macAddress) {
        for (const item of removed) {
            if (list === 'favorites')
                await targets.portalUnfavorite(id, item.id);
            else await targets.forgetRecent(id, item.id);
        }
        for (const item of newest) {
            if (list === 'favorites') {
                await targets.portalUnfavorite(id, item.id);
                await targets.portalFavorite(
                    id,
                    entryOf(item) as unknown as PortalFavoriteItem
                );
            } else await targets.portalRecent(id, entryOf(item));
        }
        return;
    }
    if (playlist.serverUrl && playlist.username) {
        await applyXtream(targets, id, list, newest, removed);
        return;
    }
    for (const item of removed) {
        if (!item.direct) continue;
        if (list === 'favorites')
            await targets.m3uFavorite(id, false, item.direct);
        else await targets.forgetRecent(id, item.direct);
    }
    for (const item of newest) {
        if (!item.direct) continue;
        if (list === 'favorites') {
            await targets.m3uFavorite(id, true, item.direct);
            continue;
        }
        await targets.m3uRecent(id, {
            source: 'm3u',
            id: item.direct,
            url: item.direct,
            title: item.n,
            channel_id: item.direct,
            poster_url: item.logo ?? '',
            tvg_id: item.epgId ?? '',
            tvg_name: item.n,
            group_title: '',
            category_id: 'live',
            added_at: new Date(item.watchedAt || Date.now()).toISOString(),
        });
    }
}
