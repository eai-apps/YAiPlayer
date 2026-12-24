/**
 * The guide window an import keeps, like the Android player: back as deep
 * as chosen (3 days by default, 7, 14 or the provider's archive) and ahead a
 * week, 3 days or everything the provider sends (Settings → EPG).
 */
export const EPG_DAYS_BACK = 3;
/** "Everything the provider sends": more than any guide carries. */
export const EPG_DAYS_AHEAD_ALL = 21;
const DAY_MS = 24 * 60 * 60 * 1000;

export function normalizeEpgDaysAhead(value: unknown): number {
    const days = Number(value);
    return days === 3 || days === EPG_DAYS_AHEAD_ALL ? days : 7;
}

export function normalizeEpgDaysBack(value: unknown): number {
    const days = Number(value);
    return Number.isFinite(days) && days > 0
        ? Math.min(14, Math.ceil(days))
        : EPG_DAYS_BACK;
}

interface WindowedProgramme {
    start: string;
    stop?: string;
}

function epochMs(value: string | undefined): number | null {
    if (!value) return null;
    const ms = Date.parse(value);
    return Number.isFinite(ms) ? ms : null;
}

export function createEpgImportWindowFilter(
    daysAhead: unknown,
    nowMs: number = Date.now(),
    daysBack: unknown = EPG_DAYS_BACK
): <T extends WindowedProgramme>(programmes: T[]) => T[] {
    // No setting handed over (tests, older callers): keep everything.
    if (daysAhead === undefined || daysAhead === null) {
        return (programmes) => programmes;
    }
    const from = new Date(nowMs);
    from.setUTCHours(0, 0, 0, 0);
    const earliest = from.getTime() - normalizeEpgDaysBack(daysBack) * DAY_MS;
    const latest = nowMs + normalizeEpgDaysAhead(daysAhead) * DAY_MS;
    return (programmes) =>
        programmes.filter((programme) => {
            const start = epochMs(programme.start);
            // A date that does not parse is kept: the database's own
            // reader decides what it means.
            if (start === null) return true;
            if (start > latest) return false;
            const stop = epochMs(programme.stop) ?? start;
            return stop >= earliest;
        });
}
