package app.yaiplayer.navi.backend;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/**
 * The network of the Kit theme (navi/kit). Its page was written as a browser extension, which may
 * ask any provider with any header; a page on 127.0.0.1 may not, so it asks here and this asks the
 * provider. Only the shell's own WebView holds the cookie that opens it: another application on the
 * device cannot use the player as an open relay.
 */
public final class KitProxy {
    private static final int MAX_REDIRECTS = 8;
    private static final int CONNECT_MS = 15_000;
    private static final int READ_MS = 60_000;

    public static final class Answer {
        public final int status;
        public final String contentType;
        /** Where the answer came from after redirects: relative addresses in it start from there. */
        public final String url;
        /** Null when there is no body (HEAD, 204, 304, a refusal). */
        public final InputStream body;
        public final long length;

        Answer(int status, String contentType, String url, InputStream body, long length) {
            this.status = status;
            this.contentType = contentType;
            this.url = url;
            this.body = body;
            this.length = length;
        }
    }

    private final String cookie;

    public KitProxy(String token) {
        this.cookie = "yaikit=" + token;
    }

    public boolean allowed(String cookieHeader) {
        if (cookieHeader == null) return false;
        for (String part : cookieHeader.split(";")) {
            if (part.trim().equals(cookie)) return true;
        }
        return false;
    }

    /** "Name: value" lines, percent-encoded as one string by the page. */
    public static Map<String, String> headers(String encoded) {
        Map<String, String> out = new LinkedHashMap<String, String>();
        if (encoded == null || encoded.isEmpty()) return out;
        String text;
        try {
            text = URLDecoder.decode(encoded.replace("+", "%2B"), "UTF-8");
        } catch (IOException | IllegalArgumentException e) {
            return out;
        }
        for (String line : text.split("\n")) {
            int colon = line.indexOf(':');
            if (colon <= 0) continue;
            String name = line.substring(0, colon).trim();
            String value = line.substring(colon + 1).trim();
            String lower = name.toLowerCase(Locale.ROOT);
            // The connection's own business, and what would let a compressed answer through unread.
            if (lower.equals("host") || lower.equals("connection") || lower.equals("content-length")
                || lower.equals("accept-encoding") || !name.matches("[A-Za-z0-9-]+")) continue;
            boolean clean = true;
            for (int i = 0; i < value.length(); i++) {
                char c = value.charAt(i);
                if (c < ' ' && c != '\t') clean = false;
            }
            if (clean) out.put(name, value);
        }
        return out;
    }

    public Answer fetch(String method, String address, Map<String, String> headers, byte[] body) throws IOException {
        URL url = new URL(address);
        String verb = method;
        byte[] sent = body;
        Map<String, String> asked = new LinkedHashMap<String, String>(headers);
        for (int hop = 0; ; hop++) {
            String scheme = url.getProtocol();
            if (!"http".equals(scheme) && !"https".equals(scheme)) throw new IOException("Unsupported address");
            HttpURLConnection connection = (HttpURLConnection) url.openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(CONNECT_MS);
            connection.setReadTimeout(READ_MS);
            connection.setRequestMethod(verb);
            connection.setRequestProperty("Accept-Encoding", "gzip");
            for (Map.Entry<String, String> header : asked.entrySet()) {
                connection.setRequestProperty(header.getKey(), header.getValue());
            }
            if (sent != null && sent.length > 0 && ("POST".equals(verb) || "PUT".equals(verb))) {
                connection.setDoOutput(true);
                connection.setFixedLengthStreamingMode(sent.length);
                try (OutputStream out = connection.getOutputStream()) {
                    out.write(sent);
                }
            }
            int status = connection.getResponseCode();
            String location = connection.getHeaderField("Location");
            if (location != null && (status == 301 || status == 302 || status == 303 || status == 307 || status == 308)) {
                connection.disconnect();
                if (hop >= MAX_REDIRECTS) throw new IOException("Too many redirects");
                URL next = new URL(url, location);
                if (status == 303 || (status != 307 && status != 308 && "POST".equals(verb))) {
                    verb = "GET";
                    sent = null;
                }
                // A provider's cookie and password are for its own host.
                if (!next.getHost().equalsIgnoreCase(url.getHost())) {
                    for (java.util.Iterator<String> names = asked.keySet().iterator(); names.hasNext(); ) {
                        String name = names.next().toLowerCase(Locale.ROOT);
                        if (name.equals("authorization") || name.equals("cookie")) names.remove();
                    }
                }
                url = next;
                continue;
            }
            String type = connection.getContentType();
            if (type == null) type = "application/octet-stream";
            InputStream stream = null;
            long length = -1;
            if (!"HEAD".equals(verb) && status != 204 && status != 304) {
                stream = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
                String encoding = connection.getContentEncoding();
                if (stream != null && encoding != null && encoding.equalsIgnoreCase("gzip")) {
                    stream = new GZIPInputStream(stream, 32 * 1024);
                } else if (stream != null) {
                    String declared = connection.getHeaderField("Content-Length");
                    if (declared != null) {
                        try {
                            length = Long.parseLong(declared.trim());
                        } catch (NumberFormatException ignored) {
                            length = -1;
                        }
                    }
                }
            }
            return new Answer(status, type, url.toString(), stream, length);
        }
    }

    /** The whole of a request's body; the page's requests are short forms. */
    public static byte[] readBody(InputStream in, int length) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(32, length));
        byte[] buffer = new byte[8192];
        int left = length;
        while (left > 0) {
            int read = in.read(buffer, 0, Math.min(left, buffer.length));
            if (read < 0) break;
            out.write(buffer, 0, read);
            left -= read;
        }
        return out.toByteArray();
    }
}
