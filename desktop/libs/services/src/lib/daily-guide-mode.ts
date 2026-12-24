/**
 * A stored guide is downloaded again on its own only in the daily-update
 * modes that include it; otherwise only a source never imported is fetched.
 */
export function isGuideRefreshAutomatic(): boolean {
    try {
        const mode = localStorage.getItem('yai.dailySync.mode');
        return mode === 'all' || mode === 'startup';
    } catch {
        return false;
    }
}
