package app.yaiplayer.navi.backend.epg;

/** The few database calls the guide needs: Android's SQLite in the app, JDBC in tests and on the stand. */
public interface EpgSql {
    interface Row {
        long number(int column);
        String text(int column);
    }

    interface Reader {
        /** False stops the read. */
        boolean row(Row row);
    }

    interface Insert {
        void run(Object... values);
        void close();
    }

    void execute(String sql, Object... values);

    void read(String sql, Reader reader, Object... values);

    Insert insert(String sql);

    void begin();

    void commit();

    void rollback();

    /** Free space where the database lives; Long.MAX_VALUE when unknown. */
    long freeBytes();
}
