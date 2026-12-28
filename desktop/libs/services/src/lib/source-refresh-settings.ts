/**
 * Navi: the refresh settings the cabinet chose for one source (SYNC_API §17).
 * A missing part leaves the device's own daily-update setting in charge.
 */
export interface SourceRefreshSettings {
    playlist?: string;
    epg?: string;
}

const KEY = 'yai.sourceRefresh.';
const startedUp = new Set<string>();

export function sourceRefreshSettings(sourceId: string): SourceRefreshSettings | null {
    try {
        const raw = localStorage.getItem(KEY + sourceId);
        return raw ? (JSON.parse(raw) as SourceRefreshSettings) : null;
    } catch {
        return null;
    }
}

export function saveSourceRefreshSettings(sourceId: string, next: SourceRefreshSettings): void {
    const merged = { ...sourceRefreshSettings(sourceId) };
    if (next.playlist) merged.playlist = next.playlist;
    if (next.epg) merged.epg = next.epg;
    localStorage.setItem(KEY + sourceId, JSON.stringify(merged));
}

/**
 * Whether a refresh with this mode is due. `last` is when the data was last
 * read; STARTUP is once per app launch.
 */
export function sourceRefreshDue(
    mode: string,
    last: number,
    launchKey: string,
    now = Date.now()
): boolean {
    if (mode === 'STARTUP') {
        if (startedUp.has(launchKey)) return false;
        startedUp.add(launchKey);
        // Read a few minutes ago (just added): nothing to repeat.
        return now - last > 10 * 60_000;
    }
    const [kind, count] = mode.startsWith('HOURS_') ? ['hours', mode.slice(6)] : mode.split(':');
    const unit = kind === 'hours' ? 3600_000 : kind === 'MANUAL' ? 24 * 3600_000 : 0;
    const every = unit * Number(count);
    return every > 0 && now - last >= every;
}
