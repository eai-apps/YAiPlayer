import app.yaiplayer.navi.backend.HttpFetcher;
import app.yaiplayer.navi.backend.KitProxy;
import app.yaiplayer.navi.backend.ShellSite;
import app.yaiplayer.navi.backend.WebBackend;
import app.yaiplayer.navi.backend.epg.EpgService;
import app.yaiplayer.navi.backend.epg.PipeSql;
import com.sun.net.httpserver.HttpServer;
import java.io.File;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;

/** The APK's own site and backend classes on a computer: args = port, assets folder, layout width (0 = phone), screen width. */
public class DevServer {
    public static void main(String[] args) throws IOException {
        int port = Integer.parseInt(args[0]);
        Path assets = Path.of(args[1]);
        int width = Integer.parseInt(args[2]);
        ShellSite site = new ShellSite(new ShellSite.AssetSource() {
            @Override public byte[] read(String path) throws IOException {
                Path file = assets.resolve(path);
                return Files.isRegularFile(file) ? Files.readAllBytes(file) : null;
            }
        }, "/api", width == 0 ? ShellSite.DEVICE_VIEWPORT : width);
        if (width != 0) site.setScreenWidth(Integer.parseInt(args[3]));
        site.setBoot("dev", width == 0 ? "phone" : "tv");
        HttpFetcher fetcher = new HttpFetcher();
        WebBackend backend = new WebBackend(fetcher, "/api", args.length < 5 ? null : new EpgService(
            new PipeSql(new File(args[4]), new File(args[5])), fetcher, 1000));
        backend.withIcons(new app.yaiplayer.navi.backend.epg.IconService(fetcher, new File(args.length < 6 ? "/tmp/navi/icons.tsv" : args[5] + ".icons"), 0));
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        server.setExecutor(Executors.newCachedThreadPool());
        KitProxy kit = new KitProxy("stand");
        server.createContext("/", exchange -> {
            try (exchange) {
                String path = exchange.getRequestURI().getPath();
                if (path.startsWith("/api")) {
                    Map<String, List<String>> query = new HashMap<>();
                    String raw = exchange.getRequestURI().getRawQuery();
                    if (raw != null) for (String pair : raw.split("&")) {
                        int eq = pair.indexOf('=');
                        String key = URLDecoder.decode(eq < 0 ? pair : pair.substring(0, eq), StandardCharsets.UTF_8);
                        query.computeIfAbsent(key, k -> new ArrayList<>())
                            .add(eq < 0 ? "" : URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
                    }
                    String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                    WebBackend.Response r = backend.handle(exchange.getRequestMethod(), path.substring(4), query, body.isEmpty() ? null : body);
                    r.headers.forEach((k, v) -> exchange.getResponseHeaders().set(k, v));
                    send(exchange, r.status, r.contentType, r.openBody().readAllBytes());
                    return;
                }
                if (path.equals("/kit-net")) {
                    if (!kit.allowed(exchange.getRequestHeaders().getFirst("Cookie"))) {
                        send(exchange, 403, "text/plain", new byte[0]);
                        return;
                    }
                    String u = URLDecoder.decode(exchange.getRequestURI().getRawQuery().substring(2), StandardCharsets.UTF_8);
                    KitProxy.Answer a = kit.fetch(exchange.getRequestMethod(), u,
                        KitProxy.headers(exchange.getRequestHeaders().getFirst("x-yai-headers")), exchange.getRequestBody().readAllBytes());
                    exchange.getResponseHeaders().set("x-yai-url", a.url);
                    send(exchange, a.status, a.contentType, a.body == null ? new byte[0] : a.body.readAllBytes());
                    return;
                }
                ShellSite.Resource res = site.serve(path);
                // The app gives its WebView the cookie itself; the stand's browser gets it with the page.
                if (path.startsWith("/kit/")) exchange.getResponseHeaders().add("Set-Cookie", "yaikit=stand; Path=/kit-net; SameSite=Strict");
                exchange.getResponseHeaders().set("Cache-Control", res.cacheControl);
                send(exchange, res.status, res.contentType, res.body);
            } catch (RuntimeException | IOException e) {
                e.printStackTrace();
            }
        });
        server.start();
        System.out.println("listening " + port);
    }

    private static void send(com.sun.net.httpserver.HttpExchange exchange, int status, String type, byte[] body) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", type);
        exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
        if (body.length > 0) exchange.getResponseBody().write(body);
    }
}
