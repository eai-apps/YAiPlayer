package app.yaiplayer.navi.backend.epg;

import com.sun.net.httpserver.HttpServer;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.GZIPOutputStream;

import app.yaiplayer.navi.backend.HttpFetcher;

public class IconServiceTest {
    private static void check(boolean ok, String what) {
        if (!ok) throw new IllegalStateException(what);
    }

    public void testKeysJoinSpellingsOfOneChannel() {
        check(IconService.key("Первый канал").equals(IconService.key("первый_КАНАЛ")), "case and signs");
        check(IconService.plainKey("Россия 1 HD").equals(IconService.key("Россия 1")), "quality");
        check(IconService.plainKey("ICTV [UA]").equals("ictv"), "brackets");
        check(IconService.plainKey("HD").equals("hd"), "a name made of a mark only");
        check(!IconService.plainKey("Россия 1").equals(IconService.plainKey("Россия 2")), "numbers stay");
    }

    /** Only the channels at the head of the guide are read, and a second start answers from the file. */
    public void testReadsHeadOfGuideAndKeepsIt() throws Exception {
        AtomicInteger sent = new AtomicInteger();
        AtomicInteger asked = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/guide", exchange -> {
            asked.incrementAndGet();
            exchange.sendResponseHeaders(200, 0);
            try (java.io.OutputStream out = exchange.getResponseBody()) {
                ByteArrayOutputStream head = new ByteArrayOutputStream();
                GZIPOutputStream zip = new GZIPOutputStream(head, true);
                zip.write(("<tv><channel id=\"ictv\"><display-name>ICTV</display-name><icon src=\"http://x/ictv.png\"/></channel>"
                    + "<channel id=\"none\"><display-name>None</display-name></channel>").getBytes(StandardCharsets.UTF_8));
                byte[] row = "<programme start=\"20261224200000 +0000\" stop=\"20261224210000 +0000\" channel=\"ictv\"><title>T</title></programme>".getBytes(StandardCharsets.UTF_8);
                java.util.Random random = new java.util.Random(1);
                for (int i = 0; i < 400_000; i++) {
                    zip.write(row);
                    zip.write(("<!--" + random.nextLong() + "-->").getBytes(StandardCharsets.UTF_8));
                    if (head.size() > 32_768) {
                        out.write(head.toByteArray());
                        sent.addAndGet(head.size());
                        head.reset();
                    }
                }
            } catch (IOException e) {
                // The reader left, as it should.
            }
        });
        server.start();
        File file = File.createTempFile("icons", ".tsv");
        file.delete();
        String[] sources = { "http://127.0.0.1:" + server.getAddress().getPort() + "/guide" };
        try {
            IconService icons = new IconService(new HttpFetcher(), file, 0, sources);
            Map<String, Object> answer = null;
            for (int i = 0; i < 100; i++) {
                answer = icons.find(Arrays.asList("ICTV HD", "None", 5));
                if (Boolean.TRUE.equals(answer.get("ready"))) break;
                Thread.sleep(50);
            }
            check(Boolean.TRUE.equals(answer.get("ready")), "ready");
            check("{ICTV HD=http://x/ictv.png}".equals(String.valueOf(answer.get("icons"))), "icons " + answer);
            check(sent.get() < 4_000_000, "read " + sent.get() + " bytes");
            IconService again = new IconService(new HttpFetcher(), file, 0, sources);
            for (int i = 0; i < 100; i++) {
                answer = again.find(Arrays.asList("ictv"));
                if (Boolean.TRUE.equals(answer.get("ready"))) break;
                Thread.sleep(20);
            }
            check(((Map<?, ?>) answer.get("icons")).size() == 1, "kept");
            check(asked.get() == 1, "asked " + asked.get());
        } finally {
            server.stop(0);
            file.delete();
        }
    }
}
