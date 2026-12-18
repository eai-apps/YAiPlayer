import type Database from 'better-sqlite3';
import type { CompactDatabaseResult } from '@iptvnator/shared/interfaces';
import { compactDatabase } from './storage-usage.operations';

const DAY_MS = 24 * 60 * 60 * 1000;

export interface EpgWindowCleanupPayload {
    daysBack?: number;
    daysAhead?: number;
}

export interface EpgWindowCleanupResult {
    deleted: number;
    compact: CompactDatabaseResult;
}

/**
 * Weekly guide cleanup (YAiPlayer): programmes outside the kept window —
 * older than the archive depth or further ahead than the chosen days — are
 * removed, then the file is compacted so the space really comes back.
 * Only canonical ISO times are compared; older text formats are left to the
 * import's own prune.
 */
export function cleanupEpgWindow(
    sqlite: Database.Database,
    filePath: string,
    payload?: unknown
): EpgWindowCleanupResult {
    const input = (payload ?? {}) as EpgWindowCleanupPayload;
    const back = Math.min(14, Math.max(1, Number(input.daysBack) || 3));
    const ahead = Number(input.daysAhead) === 3 ? 3 : 7;
    const now = Date.now();
    const dayStart = new Date(now);
    dayStart.setUTCHours(0, 0, 0, 0);
    const earliest = new Date(dayStart.getTime() - back * DAY_MS).toISOString();
    const latest = new Date(now + ahead * DAY_MS).toISOString();
    let deleted = 0;
    try {
        const result = sqlite
            .prepare(
                `DELETE FROM epg_programs
                 WHERE start LIKE '____-__-__T%'
                   AND (start > ? OR (stop LIKE '____-__-__T%' AND stop < ?))`
            )
            .run(latest, earliest);
        deleted = result.changes;
    } catch {
        // No guide table yet: nothing to clean.
    }
    return { deleted, compact: compactDatabase(sqlite, filePath) };
}
