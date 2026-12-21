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
    // channel_id and source_url are leading columns of the composite indexes
    // (time_range / source_time_range): the separate indexes only cost space.
    let droppedIndexes = 0;
    for (const name of ['idx_epg_programs_channel', 'idx_epg_programs_source']) {
        try {
            const exists = sqlite
                .prepare("SELECT 1 FROM sqlite_master WHERE type='index' AND name=?")
                .get(name);
            if (exists) {
                sqlite.exec(`DROP INDEX IF EXISTS ${name}`);
                droppedIndexes += 1;
            }
        } catch {
            // Busy or no table: try again next run.
        }
    }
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
    // A daily run must not rewrite a multi-gigabyte file for nothing.
    const pages = Number(Object.values((sqlite.pragma('page_count') as Record<string, unknown>[])[0] ?? {})[0] ?? 0);
    const free = Number(Object.values((sqlite.pragma('freelist_count') as Record<string, unknown>[])[0] ?? {})[0] ?? 0);
    const worthCompacting = droppedIndexes > 0 || (pages > 0 && free / pages > 0.1);
    if (!worthCompacting) {
        return {
            deleted,
            compact: { status: 'compacted', beforeBytes: 0, afterBytes: 0 } satisfies CompactDatabaseResult,
        };
    }
    return { deleted, compact: compactDatabase(sqlite, filePath) };
}
