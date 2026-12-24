package app.yaiplayer.navi.account;

import android.graphics.Bitmap;
import android.util.Base64;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.qrcode.QRCodeWriter;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import app.yaiplayer.navi.ui.MainActivity;

/** Loopback-only bridge: account HTTP with pinned relays, and a QR image for TV sign-in. */
public final class NaviAccountBridge {
    private static final ExecutorService EXECUTOR = Executors.newFixedThreadPool(3);

    private NaviAccountBridge() {}

    public static void handle(MainActivity activity, String raw) {
        EXECUTOR.execute(() -> {
            String id = "";
            JSONObject reply = new JSONObject();
            try {
                JSONObject message = new JSONObject(raw == null ? "{}" : raw);
                id = message.optString("id", "");
                String op = message.optString("op", "");
                if ("qr".equals(op)) {
                    reply.put("ok", true).put("dataUrl", qr(message.optString("text", "")));
                } else if ("http".equals(op)) {
                    NaviHttp.Result result = NaviHttp.exchange(
                        message.optString("method", "GET"),
                        message.optString("path", ""),
                        message.optString("body", ""),
                        message.optString("client", ""),
                        message.optString("authorization", ""));
                    reply.put("ok", true).put("status", result.status).put("body", result.body);
                } else {
                    reply.put("ok", false).put("error", "unknown");
                }
            } catch (Exception e) {
                try {
                    // The class name only: a message could carry an address or a token.
                    reply.put("ok", false).put("error", e.getClass().getSimpleName());
                } catch (org.json.JSONException ignored) {
                    reply = new JSONObject();
                }
            }
            String script = "window.__naviHttpDone && window.__naviHttpDone("
                + JSONObject.quote(id) + "," + reply + ")";
            activity.reply(script);
        });
    }

    static String qr(String text) throws Exception {
        if (text == null || text.isEmpty() || text.length() > 2048) throw new IllegalArgumentException("qr");
        com.google.zxing.common.BitMatrix matrix = new QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 360, 360);
        Bitmap bitmap = Bitmap.createBitmap(matrix.getWidth(), matrix.getHeight(), Bitmap.Config.ARGB_8888);
        for (int y = 0; y < matrix.getHeight(); y++) {
            for (int x = 0; x < matrix.getWidth(); x++) {
                bitmap.setPixel(x, y, matrix.get(x, y) ? 0xFF0E1513 : 0xFFFFFFFF);
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
        bitmap.recycle();
        return "data:image/png;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
    }
}
