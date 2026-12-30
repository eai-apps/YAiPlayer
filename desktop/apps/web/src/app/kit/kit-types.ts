/** What Kit's page (desktop/kit/desk) and the app say to each other. */
export interface KitItem {
    k: number;
    id: string;
    n: string;
    logo?: string;
    cmd?: string;
    direct?: string;
    epgId?: string;
    watchedAt?: number;
}

export interface KitChannel {
    url: string;
    name: string;
    group: { title: string };
    tvg: { id: string; name: string; logo: string };
}

export interface KitRow {
    _id: string;
    title: string;
    userAgent?: string;
    epgUrls?: string[];
    macAddress?: string;
    portalUrl?: string;
    serverUrl?: string;
    username?: string;
    password?: string;
    url?: string;
    fromFile: boolean;
    lastUsage?: string;
    favorites: unknown[];
    recentlyViewed: unknown[];
    playlist: { items: KitChannel[] };
}

export interface KitXtreamEntry {
    xtream_id: number;
    type: 'live' | 'movie';
    title: string;
    poster_url: string;
}

export interface KitState {
    lang: string;
    rows: KitRow[];
    xtreamFavorites: Record<string, string[]>;
    xtreamRecents: Record<string, { id: string; viewedAt: string }[]>;
    xtreamItems: Record<string, KitXtreamEntry[]>;
}

export interface KitPlayRequest {
    url: string;
    title: string;
    live: boolean;
    startTime?: number;
    headers?: Record<string, string>;
}
