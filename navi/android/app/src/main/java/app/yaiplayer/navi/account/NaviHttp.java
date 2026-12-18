package app.yaiplayer.navi.account;

import org.json.JSONObject;

import java.io.IOException;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

import app.yaiplayer.navi.backend.RelayPin;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * Account HTTP. The public API uses the system trust store. A relay is contacted
 * only after the leaf certificate matches the pin, and that check runs inside the
 * TLS handshake — before the request, the token or the password is written.
 */
public final class NaviHttp {
    public static final String API_HOST = "yaiplayer-api.yai-media-player.workers.dev";
    public static final String API_BASE = "https://" + API_HOST;

    private static final Relay[] RELAYS = {
        new Relay("194.26.203.2", 8443, "1311c85f3584b8627cf6434355338982486a5cf59cee06c8ebe0a5d243fdefe9"),
        new Relay("130.49.185.16", 8443, "771205b3c5f3f4ac42964970916926e5c20cff0c5d3fd2c44922351205213e40"),
        new Relay("143.246.223.135", 9443, "19c36be67ba4ee96d079c21987cff457668face6db5e803aee7c24376d5fa3b9"),
    };

    private static final OkHttpClient DIRECT = client(null);
    private static volatile Relay remembered;
    private static volatile long rememberedAt;
    private static final long REMEMBER_MS = 30L * 60L * 1000L;

    private NaviHttp() {}

    public static final class Result {
        public final int status;
        public final String body;

        Result(int status, String body) {
            this.status = status;
            this.body = body == null ? "" : body;
        }
    }

    public static Result exchange(String method, String path, String body, String clientHeader, String authorization) throws IOException {
        if (path == null || !path.startsWith("/v1/") || path.contains("..") || path.contains("://")) {
            throw new IOException("refused");
        }
        String verb = method == null ? "GET" : method.toUpperCase();
        Request.Builder builder = new Request.Builder().url(API_BASE + path);
        if (clientHeader != null && !clientHeader.isEmpty()) builder.header("X-YAi-Client", clientHeader);
        if (authorization != null && authorization.startsWith("Bearer ")) builder.header("Authorization", authorization);
        builder.header("Accept", "application/json");
        RequestBody payload = null;
        if (!"GET".equals(verb) && !"DELETE".equals(verb)) {
            payload = RequestBody.create(body == null ? "{}" : body, MediaType.get("application/json"));
        }
        builder.method(verb, payload);
        Request direct = builder.build();
        long now = System.currentTimeMillis();
        Relay warm = remembered;
        if (warm != null && now - rememberedAt < REMEMBER_MS) {
            try {
                return call(client(warm), rewrite(direct, warm));
            } catch (IOException ignored) {
                remembered = null;
            }
        }
        try {
            Result result = call(DIRECT, direct);
            remembered = null;
            return result;
        } catch (IOException directError) {
            IOException last = directError;
            for (Relay relay : RELAYS) {
                try {
                    Result result = call(client(relay), rewrite(direct, relay));
                    remembered = relay;
                    rememberedAt = now;
                    return result;
                } catch (IOException error) {
                    last = error;
                }
            }
            throw last;
        }
    }

    private static Result call(OkHttpClient client, Request request) throws IOException {
        try (Response response = client.newCall(request).execute()) {
            String text = response.body() == null ? "" : response.body().string();
            return new Result(response.code(), text);
        }
    }

    private static Request rewrite(Request request, Relay relay) {
        String path = request.url().encodedPath();
        String query = request.url().encodedQuery();
        String url = "https://" + relay.host + ":" + relay.port + path + (query == null ? "" : "?" + query);
        return request.newBuilder().url(url).build();
    }

    private static OkHttpClient client(Relay relay) {
        OkHttpClient.Builder builder = new OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false);
        if (relay == null) return builder.build();
        X509TrustManager trust = new X509TrustManager() {
            @Override
            public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
                throw new CertificateException("refused");
            }

            @Override
            public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
                try {
                    byte[] encoded = chain != null && chain.length > 0 ? chain[0].getEncoded() : null;
                    RelayPin.check(encoded, relay.pin);
                } catch (RuntimeException | java.security.cert.CertificateEncodingException e) {
                    throw new CertificateException("relay certificate mismatch");
                }
            }

            @Override
            public X509Certificate[] getAcceptedIssuers() {
                return new X509Certificate[0];
            }
        };
        try {
            SSLContext ssl = SSLContext.getInstance("TLS");
            ssl.init(null, new TrustManager[] { trust }, null);
            builder.sslSocketFactory(ssl.getSocketFactory(), trust);
            builder.hostnameVerifier((host, session) -> true);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        return builder.build();
    }

    public static JSONObject resultJson(Result result) throws org.json.JSONException {
        return new JSONObject().put("status", result.status).put("body", result.body);
    }

    private static final class Relay {
        final String host;
        final int port;
        final String pin;

        Relay(String host, int port, String pin) {
            this.host = host;
            this.port = port;
            this.pin = pin;
        }
    }
}
