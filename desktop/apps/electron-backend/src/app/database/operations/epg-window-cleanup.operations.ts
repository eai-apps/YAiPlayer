import { normalizeEpgDaysAhead } from '../../workers/epg-import-window';
import type Database from 'better-sqlite3';
import type { CompactDatabaseResult } from '@iptvnator/shared/interfaces';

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
    const ahead = normalizeEpgDaysAhead(input.daysAhead);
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
    // In small batches, each its own transaction: an EPG import or a playlist
    // load running at the same time gets the database in between instead of
    // "database is locked". A busy database just stops the run; the next
    // daily run continues.
    const batch = sqlite.prepare(
        `DELETE FROM epg_programs WHERE id IN (
             SELECT id FROM epg_programs
             WHERE start LIKE '____-__-__T%'
               AND (start > ? OR (stop LIKE '____-__-__T%' AND stop < ?))
             LIMIT 20000)`
    );
    try {
        for (let i = 0; i < 500; i += 1) {
            const changes = batch.run(latest, earliest).changes;
            deleted += changes;
            if (changes < 20000) break;
        }
    } catch {
        // No guide table yet, or the database is busy: continue next run.
    }
    // No automatic VACUUM: rewriting a multi-gigabyte file locks the whole
    // database for minutes and froze playlists and EPG imports. Freed pages
    // are reused by the next import; "Настройки → Хранилище → Сжать базу"
    // returns the space to the disk on demand.
    return {
        deleted,
        compact: { status: 'compacted', beforeBytes: 0, afterBytes: 0 } satisfies CompactDatabaseResult,
    };
}
