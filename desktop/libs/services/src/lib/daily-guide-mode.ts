/** The Android shell refreshes the open playlist and its guide every day from 06:00 unless told otherwise. */
export const DEFAULT_DAILY_MODE =
    typeof window !== 'undefined' && 'TvShell' in window ? 'all' : 'off';

/**
 * A stored guide is downloaded again on its own only in the daily-update
 * modes that include it; otherwise only a source never imported is fetched.
 */
export function isGuideRefreshAutomatic(): boolean {
    try {
        const mode = localStorage.getItem('yai.dailySync.mode') ?? DEFAULT_DAILY_MODE;
        return mode === 'all' || mode === 'startup';
    } catch {
        return false;
    }
}
