/**
 * Per-source refresh settings chosen on the site (SYNC_API §17,
 * `source_settings`). Kept by local source id on this computer only: local ids
 * mean nothing on another device, so this is never synced as a setting.
 */
export interface SourceSchedule {
    /** Revision of the site record already applied. */
    rev?: number;
    playlist?: string;
    epg?: string;
    /** Last attempt on this computer, ms. */
    playlistAt?: number;
    epgAt?: number;
}

export interface SiteSourceSettings {
    rev: number;
    playlistRefresh?: unknown;
    epgRefresh?: unknown;
}

const PREFIX = 'yai.source.schedule.';
const PLAYLIST_HOURS = [6, 12];
const EPG_HOURS = [1, 3, 6, 12, 24, 48];

export function readSourceSchedule(sourceId: string): SourceSchedule {
    try {
        return JSON.parse(localStorage.getItem(PREFIX + sourceId) ?? '{}');
    } catch {
        return {};
    }
}

export function writeSourceSchedule(
    sourceId: string,
    patch: Partial<SourceSchedule>
): void {
    try {
        localStorage.setItem(
            PREFIX + sourceId,
            JSON.stringify({ ...readSourceSchedule(sourceId), ...patch })
        );
    } catch {
        /* storage is only a convenience */
    }
}

/** A known mode, the nearest known one, or undefined (keep the device's own). */
export function parseRefreshMode(
    value: unknown,
    kind: 'playlist' | 'epg'
): string | undefined {
    if (value === 'OFF' || value === 'STARTUP') return value;
    if (typeof value !== 'string') return undefined;
    const manual = /^MANUAL:(\d+)$/.exec(value);
    if (manual) return `MANUAL:${Math.min(99, Math.max(1, Number(manual[1])))}`;
    const hours = /^HOURS_(\d+)$/.exec(value);
    if (!hours) return undefined;
    const known = kind === 'playlist' ? PLAYLIST_HOURS : EPG_HOURS;
    const wanted = Number(hours[1]);
    const nearest = known.reduce((best, item) =>
        Math.abs(item - wanted) < Math.abs(best - wanted) ? item : best
    );
    return `HOURS_${nearest}`;
}

/** Each site revision is applied once, so a later choice on this computer stays. */
export function applySiteSettings(
    sourceId: string,
    site: SiteSourceSettings
): boolean {
    const current = readSourceSchedule(sourceId);
    if (current.rev === site.rev) return false;
    writeSourceSchedule(sourceId, {
        rev: site.rev,
        playlist:
            parseRefreshMode(site.playlistRefresh, 'playlist') ??
            current.playlist,
        epg: parseRefreshMode(site.epgRefresh, 'epg') ?? current.epg,
    });
    return true;
}

/** The user chose a mode on this computer: it replaces the site's for all sources. */
export function clearSiteSchedules(): void {
    try {
        for (const key of Object.keys(localStorage)) {
            if (!key.startsWith(PREFIX)) continue;
            writeSourceSchedule(key.slice(PREFIX.length), {
                playlist: undefined,
                epg: undefined,
            });
        }
    } catch {
        /* nothing stored */
    }
}

export function isRefreshDue(
    mode: string | undefined,
    lastAt: number | undefined,
    startedThisRun: boolean,
    now = Date.now()
): boolean {
    if (!mode || mode === 'OFF') return false;
    if (mode === 'STARTUP') return !startedThisRun;
    const [name, days] = mode.split(':');
    const hours =
        name === 'MANUAL' ? Number(days) * 24 : Number(name.split('_')[1]);
    if (!hours) return false;
    return now - (lastAt ?? 0) >= hours * 3_600_000;
}

type Refresher = (playlist: never) => Promise<void>;
let refresher: Refresher | undefined;

/** The app registers its silent playlist refresh; the workspace calls it. */
export function registerSourceRefresher<T>(run: (playlist: T) => Promise<void>): void {
    refresher = run as unknown as Refresher;
}

export function runSourceRefresher<T>(playlist: T): Promise<void> {
    return refresher?.(playlist as never) ?? Promise.resolve();
}
