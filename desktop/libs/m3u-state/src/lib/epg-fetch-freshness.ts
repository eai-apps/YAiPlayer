import { isGuideRefreshAutomatic } from '@iptvnator/services';

const PREFIX = 'yai.epg.fetchedAt:';
/** A guide that came in within this time is not downloaded again on its own. */
export const EPG_AUTO_FETCH_MIN_AGE_MS = 24 * 60 * 60 * 1000;

function read(key: string): string | null {
    try {
        return localStorage.getItem(key);
    } catch {
        return null;
    }
}

/** True when this guide address was fetched less than a day ago (survives restarts). */
export function isEpgFetchFresh(url: string, now = Date.now()): boolean {
    const at = Number(read(PREFIX + url));
    return Number.isFinite(at) && at > 0 && now - at < EPG_AUTO_FETCH_MIN_AGE_MS;
}

export function markEpgFetched(url: string, now = Date.now()): void {
    try {
        localStorage.setItem(PREFIX + url, String(now));
    } catch {
        /* storage is only a convenience */
    }
}

export function wasEpgFetched(url: string): boolean {
    return !!read(PREFIX + url);
}

/** May this guide address be downloaded without the user asking? */
export function mayAutoFetchEpg(url: string): boolean {
    return isGuideRefreshAutomatic() || !read(PREFIX + url);
}
