package app.yaiplayer.navi.server;

import android.content.Context;
import android.content.res.AssetManager;
import android.util.Log;

import app.yaiplayer.navi.Prefs;
import app.yaiplayer.navi.ShellApp;
import app.yaiplayer.navi.backend.DiagnosticRedactor;
import app.yaiplayer.navi.backend.KitProxy;
import app.yaiplayer.navi.backend.ShellSite;
import app.yaiplayer.navi.backend.WebBackend;
import app.yaiplayer.navi.backend.epg.EpgService;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.net.Socket;
import java.nio.charset.Charset;
import java.util.List;
import java.util.Map;

import fi.iki.elonen.NanoHTTPD;

/**
 * The loopback HTTP server the WebView talks to:
 * <ul>
 *   <li>{@code /api/*} → the embedded web backend ({@link WebBackend});</li>
 *   <li>everything else → the bundled PWA ({@link ShellSite}) from the APK assets.</li>
 * </ul>
 * Bound to 127.0.0.1 only. The port is fixed per device (see {@link Prefs})
 * because the web app's storage (IndexedDB, localStorage) belongs to the origin.
 */
public final class TvShellServer extends NanoHTTPD {

    /** Opens the Kit theme's way to providers; given to the WebView as a cookie, new in every process. */
    private static final String KIT_TOKEN = java.util.UUID.randomUUID().toString().replace("-", "");
    private final KitProxy kit = new KitProxy(KIT_TOKEN);

    private final AssetManager assets;
    private final ShellSite site;
    private final WebBackend backend;
    private final int port;
    /** One per process: two services would write one database. */
    private static EpgService guide;
    /** Same bound as the upstream web backend (express.json limit 16kb): only tiny JSON bodies are legitimate. */
    private static final long MAX_API_BODY_BYTES = 16 * 1024;
    /** The guide is asked for whole channel lists. */
    private static final long MAX_GUIDE_BODY_BYTES = 1024 * 1024;
    private static final Charset UTF8 = Charset.forName("UTF-8");

    public TvShellServer(Context context, Prefs prefs, int port) {
        super("127.0.0.1", port);
        this.port = port;
        this.assets = context.getApplicationContext().getAssets();
        this.site = new ShellSite(new ShellSite.AssetSource() {
            @Override
            public byte[] read(String relativePath) throws IOException {
                return readAsset(relativePath);
            }
        }, "/api", prefs.useTvLayout(context) ? prefs.layoutWidth() : ShellSite.DEVICE_VIEWPORT);
        AndroidHttpFetcher fetcher = new AndroidHttpFetcher();
        this.backend = new WebBackend(fetcher, "/api", guide(context.getApplicationContext(), fetcher)).withIcons(icons(context.getApplicationContext(), fetcher));
        setAsyncRunner(new DefaultAsyncRunner() {
            @Override
            public void exec(ClientHandler handler) {
                try {
                    super.exec(handler);
                } catch (RuntimeException | Error e) {
                    // Thread.start() fails with an OutOfMemoryError when the device is short of memory:
                    // uncaught on the listener thread it would kill the app. Drop this connection only;
                    // the WebView retries it.
                    Log.w(ShellApp.TAG, "cannot serve a connection: " + DiagnosticRedactor.redact(e.toString()));
                    closed(handler);
                    handler.close();
                }
            }
        });
    }

    /** Without a guide database (full or broken storage) the player still works, only the guide is missing. */
    private static app.yaiplayer.navi.backend.epg.IconService icons;

    private static synchronized app.yaiplayer.navi.backend.epg.IconService icons(Context context, AndroidHttpFetcher fetcher) {
        if (icons == null) icons = new app.yaiplayer.navi.backend.epg.IconService(fetcher,
            new java.io.File(context.getNoBackupFilesDir(), "channel-icons.tsv"), 20_000);
        return icons;
    }

    private static synchronized EpgService guide(Context context, AndroidHttpFetcher fetcher) {
        if (guide == null) {
            try {
                guide = new EpgService(new AndroidEpgSql(context), fetcher, 12_000);
            } catch (RuntimeException e) {
                Log.e(ShellApp.TAG, "programme guide is unavailable: " + DiagnosticRedactor.redact(e.toString()));
            }
        }
        return guide;
    }

    /** NanoHTTPD's client thread catches Exception only; an Error there would take the whole app down. */
    @Override
    protected ClientHandler createClientHandler(final Socket socket, final InputStream in) {
        return new ClientHandler(in, socket) {
            @Override
            public void run() {
                try {
                    super.run(); // its finally{} closes the socket and unregisters the handler
                } catch (Error e) {
                    Log.e(ShellApp.TAG, "request thread failed: " + DiagnosticRedactor.redact(e.toString()));
                }
            }
        };
    }

    public void start() throws IOException {
        start(NanoHTTPD.SOCKET_READ_TIMEOUT, false);
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + port + "/";
    }

    public int port() {
        return port;
    }

    public String kitCookie() {
        return "yaikit=" + KIT_TOKEN + "; Path=/kit-net; SameSite=Strict; HttpOnly";
    }

    private Response relay(IHTTPSession session) throws IOException {
        if (!kit.allowed(session.getHeaders().get("cookie"))) return close(error(Response.Status.FORBIDDEN, "forbidden"));
        List<String> address = session.getParameters().get("u");
        if (address == null || address.size() != 1) return close(error(Response.Status.BAD_REQUEST, "no address"));
        byte[] body = null;
        String length = session.getHeaders().get("content-length");
        if (length != null && !"0".equals(length.trim())) {
            long declared;
            try {
                declared = Long.parseLong(length.trim());
            } catch (NumberFormatException e) {
                return close(error(Response.Status.BAD_REQUEST, "invalid Content-Length"));
            }
            if (declared < 0 || declared > MAX_GUIDE_BODY_BYTES) return close(error(Response.Status.PAYLOAD_TOO_LARGE, "request body too large"));
            body = KitProxy.readBody(session.getInputStream(), (int) declared);
        }
        KitProxy.Answer answer;
        try {
            answer = kit.fetch(session.getMethod().name(), address.get(0),
                KitProxy.headers(session.getHeaders().get("x-yai-headers")), body);
        } catch (IOException | RuntimeException e) {
            // The page tells an unreached provider from one that answered an error by this mark.
            Response failed = error(status(502), "unreachable");
            failed.addHeader("x-yai-unreached", "1");
            return failed;
        }
        Response response;
        if (answer.body == null) {
            response = newFixedLengthResponse(status(answer.status), answer.contentType, new ByteArrayInputStream(new byte[0]), 0);
        } else if (answer.length >= 0) {
            response = newFixedLengthResponse(status(answer.status), answer.contentType, answer.body, answer.length);
        } else {
            response = newChunkedResponse(status(answer.status), answer.contentType, answer.body);
        }
        response.addHeader("x-yai-url", answer.url.replace("\r", "").replace("\n", ""));
        response.addHeader("Cache-Control", "no-store");
        return response;
    }

    public void setLayoutWidth(int width) {
        site.setLayoutWidth(width);
    }

    /** Screen width in CSS px (Android dp), so index.html can pin the page scale. */
    public void setScreenWidth(int cssWidth) {
        site.setScreenWidth(cssWidth);
    }

    public void setBoot(String versionName, String deviceKind, String playerEngine) {
        site.setBoot(versionName, deviceKind);
        site.setPlayerEngine(playerEngine);
    }

    public void setPlayerEngine(String engine) {
        site.setPlayerEngine(engine);
    }

    public android.webkit.WebResourceResponse bundledResource(String path) {
        try {
            ShellSite.Resource resource = site.serve(path);
            return new android.webkit.WebResourceResponse(
                resource.contentType.split(";", 2)[0], "UTF-8",
                resource.status, resource.status == 200 ? "OK" : "Unavailable",
                java.util.Collections.singletonMap("Cache-Control", resource.cacheControl),
                new ByteArrayInputStream(resource.body));
        } catch (IOException | RuntimeException e) {
            return new android.webkit.WebResourceResponse("text/plain", "UTF-8", 404,
                "Unavailable", java.util.Collections.emptyMap(), null);
        }
    }

    private byte[] readAsset(String relativePath) throws IOException {
        InputStream in;
        try {
            in = assets.open(relativePath, AssetManager.ACCESS_STREAMING);
        } catch (FileNotFoundException e) {
            return null;
        }
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream(64 * 1024);
            byte[] buffer = new byte[16 * 1024];
            int read;
            while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
            return out.toByteArray();
        } finally {
            in.close();
        }
    }

    /** NanoHTTPD only knows a handful of statuses; the backend uses a few more (422, 502, ...). */
    private static Response.IStatus status(final int code) {
        for (Response.Status known : Response.Status.values()) {
            if (known.getRequestStatus() == code) return known;
        }
        final String reason;
        switch (code) {
            case 422: reason = "Unprocessable Entity"; break;
            case 502: reason = "Bad Gateway"; break;
            case 503: reason = "Service Unavailable"; break;
            case 504: reason = "Gateway Timeout"; break;
            default: reason = "Status " + code;
        }
        return new Response.IStatus() {
            @Override
            public String getDescription() {
                return code + " " + reason;
            }

            @Override
            public int getRequestStatus() {
                return code;
            }
        };
    }

    @Override
    public Response serve(IHTTPSession session) {
        String uri = session.getUri();
        try {
            if (uri.equals("/kit-net")) return relay(session);
            if (uri.startsWith("/api")) {
                String sub = uri.substring(4);
                String body = null;
                Method method = session.getMethod();
                if (Method.POST.equals(method) || Method.PUT.equals(method)) {
                    // NanoHTTPD trusts Content-Length and copies the whole body into a byte[] and a String;
                    // an OutOfMemoryError there is not caught by its client thread and kills the process.
                    long declared = 0;
                    String length = session.getHeaders().get("content-length");
                    if (length != null) {
                        try {
                            declared = Long.parseLong(length.trim());
                        } catch (NumberFormatException e) {
                            return close(error(Response.Status.BAD_REQUEST, "invalid Content-Length"));
                        }
                    }
                    if (declared < 0) {
                        return close(error(Response.Status.BAD_REQUEST, "invalid Content-Length"));
                    }
                    boolean guideCall = sub.startsWith("/epg/");
                    // Only the shell's own page may start downloads through the guide.
                    String origin = session.getHeaders().get("origin");
                    if (guideCall && origin != null && !baseUrl().equals(origin + "/")) {
                        return close(error(Response.Status.FORBIDDEN, "foreign origin"));
                    }
                    if (declared > (guideCall ? MAX_GUIDE_BODY_BYTES : MAX_API_BODY_BYTES)) {
                        return close(error(Response.Status.PAYLOAD_TOO_LARGE, "request body too large"));
                    }
                    // Not session.parseBody(): it spools any body of 1 KiB or more to a temp file and
                    // rethrows a failure there (full storage) as a bare java.lang.Error.
                    body = readBody(session.getInputStream(), (int) declared);
                }
                Map<String, List<String>> query = session.getParameters();
                WebBackend.Response r = backend.handle(method.name(), sub, query, body);
                // Streamed from the chunks the answer was encoded into: a /parse record of tens of
                // MB is never copied into one array.
                Response response = newFixedLengthResponse(status(r.status), r.contentType, r.openBody(), r.bodyLength());
                for (Map.Entry<String, String> header : r.headers.entrySet()) response.addHeader(header.getKey(), header.getValue());
                return response;
            }
            ShellSite.Resource res = site.serve(uri);
            Response response = newFixedLengthResponse(status(res.status), res.contentType, new ByteArrayInputStream(res.body), res.body.length);
            response.addHeader("Cache-Control", res.cacheControl);
            return response;
        } catch (IOException e) {
            Log.e(ShellApp.TAG, DiagnosticRedactor.redact("serve " + uri + " failed\n" + DiagnosticRedactor.stackTrace(e)));
            return error(Response.Status.INTERNAL_ERROR, "I/O error: " + e.getMessage());
        } catch (RuntimeException e) {
            Log.e(ShellApp.TAG, DiagnosticRedactor.redact("serve " + uri + " crashed\n" + DiagnosticRedactor.stackTrace(e)));
            return error(Response.Status.INTERNAL_ERROR, "Internal error: " + e);
        } catch (OutOfMemoryError e) {
            // NanoHTTPD's ClientHandler only catches Exception: an Error escaping serve() reaches
            // Android's default uncaught handler, which kills the whole process. Once this frame
            // unwinds the request buffers are unreachable, so answering is safe; the PWA shows the
            // message in its usual error toast (same body shape as the backend's 500 answers).
            Log.e(ShellApp.TAG, DiagnosticRedactor.redact("serve " + uri + " ran out of memory"));
            Response r = newFixedLengthResponse(status(500), "application/json; charset=utf-8",
                "{\"message\":\"The provider response is too large for this device's memory\",\"status\":500}");
            return r;
        } catch (StackOverflowError e) {
            // Same reasoning: the JSON reader bounds its nesting (Json.MAX_DEPTH), this is the
            // backstop for any other deep recursion a hostile payload might find.
            Log.e(ShellApp.TAG, DiagnosticRedactor.redact("serve " + uri + " overflowed the stack"));
            return newFixedLengthResponse(status(500), "application/json; charset=utf-8",
                "{\"message\":\"The provider response is too deeply nested for this device\",\"status\":500}");
        } catch (Error e) {
            Log.e(ShellApp.TAG, DiagnosticRedactor.redact("serve " + uri + " failed\n" + DiagnosticRedactor.stackTrace(e)));
            return close(newFixedLengthResponse(status(500), "application/json; charset=utf-8",
                "{\"message\":\"Internal error\",\"status\":500}"));
        }
    }

    /** Exactly the declared bytes (bounded by the caller), straight from the socket; null when empty. */
    private static String readBody(InputStream in, int length) throws IOException {
        if (length <= 0) return null;
        byte[] data = new byte[length];
        int off = 0;
        while (off < length) {
            int read = in.read(data, off, length - off);
            if (read == -1) break;
            off += read;
        }
        String text = new String(data, 0, off, UTF8).trim();
        return text.isEmpty() ? null : text;
    }

    /** Loopback traffic gains nothing from compression; NanoHTTPD would otherwise gzip text answers after serve(). */
    @Override
    protected boolean useGzipWhenAccepted(Response r) {
        return false;
    }

    /** The body was not read: close the socket so NanoHTTPD does not parse it as the next keep-alive request. */
    private static Response close(Response response) {
        response.addHeader("Connection", "close");
        return response;
    }

    private static Response error(Response.IStatus status, String message) {
        Response response = newFixedLengthResponse(status, "text/plain; charset=utf-8", message == null ? "" : message);
        return response;
    }
}
