import type Database from 'better-sqlite3';
import { M3U_SEARCH_FTS_TABLE_SQL } from '@iptvnator/shared/database';

/**
 * A damaged full-text index makes every write to the catalogue fail with
 * SQLITE_CORRUPT ("database disk image is malformed"), so a refresh can never
 * succeed again. Both indexes are derived data and can simply be built anew.
 */
export function isCorruptDatabaseError(error: unknown): boolean {
    const { code, message } = (error ?? {}) as {
        code?: unknown;
        message?: unknown;
    };
    return (
        String(code ?? '').startsWith('SQLITE_CORRUPT') ||
        /database disk image is malformed|fts5: corrupt/i.test(
            String(message ?? '')
        )
    );
}

/** One rebuild per connection: damage elsewhere must not repeat it for ever. */
const rebuilt = new WeakSet<Database.Database>();

/** Operations that give the same result when run a second time. */
const REPEATABLE_OPERATIONS = new Set([
    'DB_DELETE_PLAYLIST',
    'DB_DELETE_XTREAM_CONTENT',
]);

export function rebuildSearchIndexes(sqlite: Database.Database): void {
    const title = sqlite
        .prepare(
            `SELECT sql FROM sqlite_master WHERE type = 'table' AND name = 'content_title_fts'`
        )
        .get() as { sql?: string } | undefined;
    sqlite.transaction(() => {
        if (title?.sql) {
            sqlite.exec('DROP TABLE content_title_fts');
            sqlite.exec(title.sql);
            sqlite
                .prepare(
                    `INSERT INTO content_title_fts(content_title_fts) VALUES ('rebuild')`
                )
                .run();
        }
        // Playlists without an index are searched directly and indexed again
        // in the background.
        sqlite.exec('DROP TABLE IF EXISTS m3u_search_fts');
        sqlite.exec(M3U_SEARCH_FTS_TABLE_SQL);
        sqlite.exec('DELETE FROM m3u_search_index');
    })();
}

/**
 * Runs an operation and, when it hits a damaged index, rebuilds the indexes.
 * A repeatable operation is then run again; any other one reports its error and
 * works on the next try (an import that stopped half way must not be taken for
 * a finished one).
 */
export async function withSearchIndexRepair<T>(
    operation: string,
    run: () => Promise<T>,
    sqlite: () => Database.Database,
    warn: (message: string) => void
): Promise<T> {
    try {
        return await run();
    } catch (error) {
        if (!isCorruptDatabaseError(error)) throw error;
        const connection = sqlite();
        if (rebuilt.has(connection)) throw error;
        rebuilt.add(connection);
        warn(`${operation}: damaged database index, rebuilding`);
        try {
            rebuildSearchIndexes(connection);
        } catch {
            warn('the search indexes could not be rebuilt');
            throw error;
        }
        if (!REPEATABLE_OPERATIONS.has(operation)) throw error;
        return run();
    }
}
