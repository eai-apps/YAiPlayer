import { KitXtreamEntry } from './kit-types';

/**
 * Xtream favourites starred in Kit before the classic theme has that item in
 * its catalog. They wait here and move into the catalog once it has them.
 */
const KEY = 'yai-kit-pending-favorites';

function readAll(): Record<string, KitXtreamEntry[]> {
    try {
        return JSON.parse(localStorage.getItem(KEY) || '{}') || {};
    } catch {
        return {};
    }
}

export function readPendingFavorites(playlistId: string): KitXtreamEntry[] {
    return readAll()[playlistId] ?? [];
}

export function writePendingFavorites(
    playlistId: string,
    entries: KitXtreamEntry[]
): void {
    const all = readAll();
    if (entries.length) all[playlistId] = entries;
    else delete all[playlistId];
    try {
        localStorage.setItem(KEY, JSON.stringify(all));
    } catch {
        // Without storage they stay starred in Kit until it is reopened.
    }
}
