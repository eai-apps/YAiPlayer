/**
 * The guide window an import keeps, like the Android player: the archive
 * (7 days back, as the import's own prune) and 3 or 7 days ahead (setting
 * "EPG ahead"). Providers send two or three weeks ahead; storing all of it
 * grew the database to gigabytes.
 */
export const EPG_DAYS_BACK = 7;
const DAY_MS = 24 * 60 * 60 * 1000;

export function normalizeEpgDaysAhead(value: unknown): number {
    return Number(value) === 7 ? 7 : 3;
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
    keepPast = false
): <T extends WindowedProgramme>(programmes: T[]) => T[] {
    // No setting handed over (tests, older callers): keep everything.
    if (daysAhead === undefined || daysAhead === null) {
        return (programmes) => programmes;
    }
    const from = new Date(nowMs);
    from.setUTCHours(0, 0, 0, 0);
    const earliest = from.getTime() - EPG_DAYS_BACK * DAY_MS;
    const latest = nowMs + normalizeEpgDaysAhead(daysAhead) * DAY_MS;
    return (programmes) =>
        programmes.filter((programme) => {
            const start = epochMs(programme.start);
            // A date that does not parse is kept: the database's own
            // reader decides what it means.
            if (start === null) return true;
            if (start > latest) return false;
            const stop = epochMs(programme.stop) ?? start;
            return keepPast || stop >= earliest;
        });
}
