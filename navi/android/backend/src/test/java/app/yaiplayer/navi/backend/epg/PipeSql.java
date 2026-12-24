package app.yaiplayer.navi.backend.epg;

import app.yaiplayer.navi.backend.Json;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** {@link EpgSql} on a computer, through the system's Python (navi/dev/sqlite_pipe.py). */
public final class PipeSql implements EpgSql {
    private final BufferedWriter out;
    private final BufferedReader in;

    public PipeSql(File script, File database) throws IOException {
        Process process = new ProcessBuilder("python3", script.getPath(), database.getPath())
            .redirectError(ProcessBuilder.Redirect.INHERIT).start();
        out = new BufferedWriter(new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8));
        in = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8));
        Runtime.getRuntime().addShutdownHook(new Thread(process::destroy));
    }

    private synchronized List<?> send(String kind, String sql, Object... values) {
        try {
            out.write(Json.write(Arrays.asList(kind, sql, new ArrayList<Object>(Arrays.asList(values)))));
            out.write('\n');
            out.flush();
            Object answer = Json.parse(in.readLine());
            if (answer instanceof Map) throw new IllegalStateException(String.valueOf(((Map<?, ?>) answer).get("error")));
            return (List<?>) answer;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override public void execute(String sql, Object... values) { send("run", sql, values); }

    @Override public void read(String sql, Reader reader, Object... values) {
        for (Object item : send("read", sql, values)) {
            final List<?> row = (List<?>) item;
            boolean more = reader.row(new Row() {
                @Override public long number(int column) { return row.get(column) == null ? 0 : ((Number) row.get(column)).longValue(); }
                @Override public String text(int column) { return (String) row.get(column); }
            });
            if (!more) return;
        }
    }

    @Override public Insert insert(String sql) {
        return new Insert() {
            @Override public void run(Object... values) { send("run", sql, values); }
            @Override public void close() { }
        };
    }

    @Override public void begin() { execute("BEGIN IMMEDIATE"); }
    @Override public void commit() { execute("COMMIT"); }
    @Override public void rollback() { execute("ROLLBACK"); }
    @Override public long freeBytes() { return Long.MAX_VALUE; }
}
