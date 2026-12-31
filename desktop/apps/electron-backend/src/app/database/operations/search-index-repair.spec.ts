import {
    isCorruptDatabaseError,
    withSearchIndexRepair,
} from './search-index-repair';

const corrupt = Object.assign(new Error('database disk image is malformed'), {
    code: 'SQLITE_CORRUPT_VTAB',
});

function sqliteStub() {
    const statements: string[] = [];
    const stub = {
        prepare: (sql: string) => ({
            get: () => ({ sql: 'CREATE VIRTUAL TABLE content_title_fts' }),
            run: () => statements.push(sql),
        }),
        exec: (sql: string) => statements.push(sql),
        transaction: (run: () => void) => run,
    };
    return { statements, sqlite: () => stub as never };
}

describe('search index repair', () => {
    it('recognises a damaged database', () => {
        expect(isCorruptDatabaseError(corrupt)).toBe(true);
        expect(isCorruptDatabaseError(new Error('network'))).toBe(false);
    });

    it('rebuilds the indexes and repeats a deletion once', async () => {
        const { statements, sqlite } = sqliteStub();
        const run = jest
            .fn()
            .mockRejectedValueOnce(corrupt)
            .mockResolvedValue('done');

        await expect(
            withSearchIndexRepair(
                'DB_DELETE_XTREAM_CONTENT',
                run,
                sqlite,
                jest.fn()
            )
        ).resolves.toBe('done');
        expect(run).toHaveBeenCalledTimes(2);
        expect(statements).toContain('DELETE FROM m3u_search_index');
    });

    it('does not repeat an import, and leaves other errors alone', async () => {
        const { statements, sqlite } = sqliteStub();
        const run = jest.fn().mockRejectedValue(corrupt);

        await expect(
            withSearchIndexRepair('DB_SAVE_CONTENT', run, sqlite, jest.fn())
        ).rejects.toBe(corrupt);
        expect(run).toHaveBeenCalledTimes(1);

        statements.length = 0;
        const other = new Error('network');
        await expect(
            withSearchIndexRepair(
                'DB_SAVE_CONTENT',
                () => Promise.reject(other),
                sqlite,
                jest.fn()
            )
        ).rejects.toBe(other);
        expect(statements).toEqual([]);
    });
});
