package app.yaiplayer.navi.backend.epg;

import app.yaiplayer.navi.backend.HttpFetcher;
import app.yaiplayer.navi.backend.Json;

import com.sun.net.httpserver.HttpServer;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.zip.GZIPOutputStream;

/** The guide from an address to the answers the page gets, on a real SQLite. */
public class EpgServiceTest {
    private static final long HOUR = 3600;
    private final long now = System.currentTimeMillis() / 1000;
    private volatile byte[] document = new byte[0];
    private volatile int status = 200;
    private HttpServer server;
    private String base;
    private EpgService service;
    private File folder;

    private void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool(r -> { Thread t = new Thread(r); t.setDaemon(true); return t; }));
        server.createContext("/", exchange -> {
            byte[] body = document;
            exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
            if (body.length > 0) exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
        folder = Files.createTempDirectory("guide").toFile();
        open();
    }

    private void open() throws Exception {
        File script = new File("navi/dev/sqlite_pipe.py").getAbsoluteFile();
        for (File at = new File("").getAbsoluteFile(); at != null && !script.isFile(); at = at.getParentFile()) script = new File(at, "dev/sqlite_pipe.py");
        service = new EpgService(new PipeSql(script, new File(folder, "guide.db")), new HttpFetcher(), 0);
    }

    private static String time(long at) {
        return XmltvTime.iso(at).replaceAll("[-T:]", "").substring(0, 14) + " +0000";
    }

    private static String programme(String channel, long start, long stop, String title) {
        return "<programme channel=\"" + channel + "\" start=\"" + time(start) + "\"" + (stop == 0 ? "" : " stop=\"" + time(stop) + "\"")
            + "><title lang=\"ru\">" + title + "</title><desc>О передаче &amp; гостях</desc><category>Новости</category></programme>\n";
    }

    private void guide(String first) {
        document = ("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<!DOCTYPE tv SYSTEM \"xmltv.dtd\">\n<tv>"
            + "<channel id=\"perviy.ru\"><display-name>Первый канал</display-name><icon src=\"http://i/1.png\"/></channel>"
            + "<channel id=\"perviy2\"><display-name>Первый канал +2</display-name></channel>"
            + "<channel id=\"empty\"><display-name>Пустой</display-name></channel>"
            + programme("perviy.ru", now - HOUR, now + HOUR, first)
            + programme("perviy.ru", now + HOUR, now + 2 * HOUR, "Вечерний фильм")
            + programme("perviy.ru", now + 30 * 24 * HOUR, now + 31 * 24 * HOUR, "Слишком далеко")
            + programme("perviy2", now - 10, 0, "Без конца")
            + programme("perviy2", now + 600, now + 1200, "Следом")
            + "</tv>").getBytes(StandardCharsets.UTF_8);
    }

    @SuppressWarnings("unchecked")
    private <T> T call(String name, Object... args) {
        // Through JSON, as the page calls it.
        return (T) Json.parse(Json.write(service.call(name, (List<?>) Json.parse(Json.write(Arrays.asList(args))))));
    }

    private static void check(String what, Object expected, Object actual) {
        if (!String.valueOf(expected).equals(String.valueOf(actual))) throw new IllegalStateException(what + ": expected " + expected + ", was " + actual);
    }

    private static Object title(Object program) {
        return program == null ? null : ((Map<?, ?>) program).get("title");
    }

    private Object airing(String key, String... sources) {
        Map<String, Object> options = Json.object();
        options.put("sourceUrls", Arrays.asList(sources));
        return title(this.<Map<String, Object>>call("getCurrentProgramsBatch", Arrays.asList(key), options).get(key));
    }

    public void testGuideIsLoadedAndFoundByIdNameAndQualityMark() throws Exception {
        start();
        guide("Новости");
        String url = base + "/guide.xml";
        Map<String, Object> result = call("fetchEpg", Arrays.asList(url), Json.object());
        check("loaded", true, result.get("success"));
        for (String key : new String[] {"perviy.ru", "PERVIY.RU", "Первый канал", "первый КАНАЛ", "Первый канал HD", "Первый канал (FHD)"}) check(key, "Новости", airing(key, url));
        check("time shift is another channel", "Без конца", airing("Первый канал +2 HD", url));
        check("unknown", null, airing("Второй", url));
        check("another source", null, airing("perviy.ru", base + "/other.xml"));
        List<Map<String, Object>> day = call("getChannelPrograms", "Первый канал", Json.object());
        check("window", 2, day.size());
        check("text", "О передаче & гостях", day.get(0).get("desc"));
        check("instant", XmltvTime.iso(now - HOUR), day.get(0).get("start"));
        List<Map<String, Object>> second = call("getChannelPrograms", "perviy2", Json.object());
        check("missing end", XmltvTime.iso(now + 600), second.get(0).get("stop"));
        Map<String, Object> window = Json.object();
        window.put("channelIds", Arrays.asList("Первый канал HD", "Пустой", "нет"));
        window.put("fromMs", now * 1000);
        window.put("toMs", (now + 3 * HOUR) * 1000);
        check("coverage", "[Первый канал HD]", call("getEpgProgramCoverage", window));
        Map<String, List<Object>> rows = call("getEpgProgramsForChannels", window);
        check("guide", "2/0/0", rows.get("Первый канал HD").size() + "/" + rows.get("Пустой").size() + "/" + rows.get("нет").size());
        Map<String, Map<String, Object>> info = call("getEpgChannelMetadata", Arrays.asList("Первый канал HD"), Json.object());
        check("logo", "http://i/1.png", info.get("Первый канал HD").get("iconUrl"));
        List<Map<String, Object>> found = call("searchEpgPrograms", "ВЕЧЕР", 10);
        check("search", "1 Первый канал", found.size() + " " + found.get(0).get("channelName"));
        check("channels", 2, this.<List<Object>>call("searchEpgChannels", "первый", 10).size());
        call("setEpgMapping", "Мой канал", "perviy.ru", "p1");
        check("mapping", "Новости", airing("Мой канал", url));
        open();
        check("kept after a restart", "Новости", airing("Мой канал", url));
        check("fresh", "[" + url + "]", this.<Map<String, Object>>call("fetchEpg", Arrays.asList(url), Json.object()).get("skipped"));
        call("reconcileEpgSources", Arrays.asList(base + "/other.xml"), true);
        call("clearEpgDataForSource", "none");
        check("removed", null, airing("perviy.ru"));
        server.stop(0);
    }

    public void testFailuresKeepTheStoredGuide() throws Exception {
        start();
        guide("Первая");
        String url = base + "/guide.xml.gz";
        byte[] plain = document;
        ByteArrayOutputStream packed = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(packed)) { gzip.write(plain); }
        document = packed.toByteArray();
        check("gzip", true, this.<Map<String, Object>>call("fetchEpg", Arrays.asList(url), Json.object()).get("success"));
        document = Arrays.copyOf(plain, plain.length - 200);
        Map<String, Object> damaged = call("forceFetchEpg", url, Json.object());
        check("damaged", false, damaged.get("success"));
        check("old guide stays", "Первая", airing("perviy.ru"));
        status = 404;
        check("http error", "HTTP 404", this.<Map<String, Object>>call("forceFetchEpg", url, Json.object()).get("message"));
        status = 200;
        document = "<html><body>no</body></html>".getBytes(StandardCharsets.UTF_8);
        check("not a guide", false, this.<Map<String, Object>>call("forceFetchEpg", url, Json.object()).get("success"));
        check("still there", "Первая", airing("perviy.ru"));
        guide("Вторая");
        check("replaced", true, this.<Map<String, Object>>call("forceFetchEpg", url, Json.object()).get("success"));
        check("new guide", "Вторая", airing("perviy.ru"));
        Map<String, Object> progress = call("progress", 0);
        List<Map<String, Object>> events = (List<Map<String, Object>>) progress.get("events");
        check("events end with", "complete", events.get(events.size() - 1).get("status"));
        check("idle", false, progress.get("active"));
        server.stop(0);
    }

    public void testTimes() {
        check("offset", XmltvTime.parse("20261224060000 +0300"), XmltvTime.parse("20261224030000"));
        check("minutes", XmltvTime.parse("202612240600 -0130"), XmltvTime.parse("20261224073000 +0000"));
        check("iso", XmltvTime.parse("2026-12-24T06:00:00+03:00"), XmltvTime.parse("20261224030000 UTC"));
        check("round trip", "2028-02-29T23:59:58.000Z", XmltvTime.iso(XmltvTime.parse("20280229235958")));
        check("broken", Long.MIN_VALUE, XmltvTime.parse("soon"));
    }
}
