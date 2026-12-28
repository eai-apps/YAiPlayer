package app.yaiplayer.navi.server;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteStatement;

import app.yaiplayer.navi.backend.epg.EpgSql;

import java.io.File;

/** The programme guide's own database file, apart from the app's settings: it can always be loaded again. */
final class AndroidEpgSql implements EpgSql {
    private final File file;
    private final SQLiteDatabase database;

    AndroidEpgSql(Context context) {
        file = new File(context.getNoBackupFilesDir(), "guide.db");
        SQLiteDatabase opened;
        try {
            opened = open(file);
        } catch (RuntimeException damaged) {
            SQLiteDatabase.deleteDatabase(file);
            opened = open(file);
        }
        database = opened;
    }

    private static SQLiteDatabase open(File file) {
        // WAL: the screen reads the stored guide while a new one is written.
        SQLiteDatabase database = SQLiteDatabase.openDatabase(file.getPath(), null,
            SQLiteDatabase.CREATE_IF_NECESSARY | SQLiteDatabase.ENABLE_WRITE_AHEAD_LOGGING);
        database.execSQL("PRAGMA synchronous=NORMAL");
        return database;
    }

    @Override public void execute(String sql, Object... values) {
        database.execSQL(sql, values);
    }

    @Override public void read(String sql, Reader reader, Object... values) {
        // Numbers must be bound as numbers: a text never equals an INTEGER expression.
        try (Cursor cursor = database.rawQueryWithFactory((db, driver, table, query) -> {
            for (int i = 0; i < values.length; i++) {
                if (values[i] instanceof Number) query.bindLong(i + 1, ((Number) values[i]).longValue());
                else query.bindString(i + 1, String.valueOf(values[i]));
            }
            return new android.database.sqlite.SQLiteCursor(driver, table, query);
        }, sql, null, null)) {
            Row row = new Row() {
                @Override public long number(int column) { return cursor.getLong(column); }
                @Override public String text(int column) { return cursor.getString(column); }
            };
            while (cursor.moveToNext()) if (!reader.row(row)) return;
        }
    }

    @Override public Insert insert(String sql) {
        SQLiteStatement statement = database.compileStatement(sql);
        return new Insert() {
            @Override public void run(Object... values) {
                for (int i = 0; i < values.length; i++) {
                    Object value = values[i];
                    if (value == null) statement.bindNull(i + 1);
                    else if (value instanceof Number) statement.bindLong(i + 1, ((Number) value).longValue());
                    else statement.bindString(i + 1, value.toString());
                }
                statement.executeInsert();
            }

            @Override public void close() { statement.close(); }
        };
    }

    // Non-exclusive: readers keep the last committed guide.
    @Override public void begin() { database.beginTransactionNonExclusive(); }

    @Override public void commit() {
        database.setTransactionSuccessful();
        database.endTransaction();
    }

    @Override public void rollback() { database.endTransaction(); }

    @Override public long freeBytes() { return file.getParentFile().getUsableSpace(); }
}
