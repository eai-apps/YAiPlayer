package app.yaiplayer.navi.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Date;
import java.util.Locale;
import java.util.UUID;

import app.yaiplayer.navi.Prefs;
import app.yaiplayer.navi.R;
import app.yaiplayer.navi.backend.DiagnosticRedactor;

/**
 * What went wrong lately, without addresses, logins or codes. A TV shows a QR code and gives the text to the
 * phone in the same network; a phone hands it to any app. Nothing is sent anywhere by itself.
 */
public final class NaviLog {
    private static final int KEPT = 300;
    private static final int OPEN_MS = 5 * 60 * 1000;
    private static final ArrayDeque<String> LINES = new ArrayDeque<>();

    private NaviLog() {}

    public static void add(String line) {
        String text = new SimpleDateFormat("dd.MM HH:mm:ss", Locale.ROOT).format(new Date()) + "  " + DiagnosticRedactor.redact(line);
        synchronized (LINES) {
            if (LINES.size() >= KEPT) LINES.removeFirst();
            LINES.addLast(text);
        }
    }

    private static String report(Activity activity) {
        StringBuilder out = new StringBuilder("YAiPlayer Navi ").append(MainActivity.appVersion(activity)).append('\n')
            .append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append(", Android ").append(Build.VERSION.RELEASE)
            .append(" (").append(Build.VERSION.SDK_INT).append(")\n")
            .append(MainActivity.screenInfo(activity)).append('\n');
        android.app.ActivityManager.MemoryInfo memory = new android.app.ActivityManager.MemoryInfo();
        ((android.app.ActivityManager) activity.getSystemService(Activity.ACTIVITY_SERVICE)).getMemoryInfo(memory);
        out.append("Memory: ").append(memory.totalMem >> 20).append(" MB, free ").append(memory.availMem >> 20).append(" MB\n");
        android.content.pm.PackageInfo web = android.webkit.WebView.getCurrentWebViewPackage();
        if (web != null) out.append("WebView: ").append(web.versionName).append('\n');
        out.append("Player: ").append(new Prefs(activity).playerEngine()).append("\n\n");
        synchronized (LINES) {
            for (String line : LINES) out.append(line).append('\n');
            if (LINES.isEmpty()) out.append("-\n");
        }
        return out.toString();
    }

    public static void share(Activity activity) {
        String text = report(activity);
        if (!Prefs.isTvDevice(activity)) {
            activity.startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, "YAiPlayer Navi").putExtra(Intent.EXTRA_TEXT, text), null));
            return;
        }
        String host = lanAddress();
        ServerSocket socket = null;
        try {
            if (host != null) socket = new ServerSocket(0);
        } catch (IOException e) {
            // Shown as "no network" below.
        }
        if (socket == null) {
            new AlertDialog.Builder(activity).setTitle(R.string.log_title).setMessage(R.string.log_no_network)
                .setPositiveButton(android.R.string.ok, null).show();
            return;
        }
        String token = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String address = "http://" + host + ":" + socket.getLocalPort() + "/log?t=" + token;
        ServerSocket server = socket;
        Thread thread = new Thread(() -> serve(server, token, text), "navi-log");
        thread.setDaemon(true);
        thread.start();

        float density = activity.getResources().getDisplayMetrics().density;
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        int pad = Math.round(20 * density);
        box.setPadding(pad, pad, pad, 0);
        TextView hint = new TextView(activity);
        hint.setText(R.string.log_hint);
        hint.setTextColor(0xFFDCEBE6);
        hint.setTextSize(16);
        hint.setGravity(Gravity.CENTER);
        ImageView code = new ImageView(activity);
        Bitmap picture = qr(address);
        if (picture != null) code.setImageBitmap(picture);
        TextView plain = new TextView(activity);
        plain.setText(address);
        plain.setTextColor(0xFF8FF3E4);
        plain.setTextSize(13);
        plain.setGravity(Gravity.CENTER);
        int side = Math.round(200 * density);
        LinearLayout.LayoutParams codeSize = new LinearLayout.LayoutParams(side, side);
        codeSize.topMargin = codeSize.bottomMargin = Math.round(12 * density);
        box.addView(hint);
        box.addView(code, codeSize);
        box.addView(plain);
        AlertDialog dialog = new AlertDialog.Builder(activity).setTitle(R.string.log_title).setView(box)
            .setPositiveButton(android.R.string.ok, null).create();
        Handler ui = new Handler(Looper.getMainLooper());
        Runnable close = () -> {
            if (dialog.isShowing()) dialog.dismiss();
        };
        dialog.setOnDismissListener(closed -> {
            ui.removeCallbacks(close);
            try {
                server.close();
            } catch (IOException e) {
                // Closed already.
            }
        });
        ui.postDelayed(close, OPEN_MS);
        dialog.show();
    }

    private static void serve(ServerSocket server, String token, String text) {
        while (!server.isClosed()) {
            try (Socket client = server.accept()) {
                client.setSoTimeout(5000);
                String line = new BufferedReader(new InputStreamReader(client.getInputStream(), StandardCharsets.US_ASCII)).readLine();
                boolean known = line != null && line.startsWith("GET /log?t=" + token + " ");
                byte[] body = (known ? text : "Not found\n").getBytes(StandardCharsets.UTF_8);
                OutputStream out = client.getOutputStream();
                out.write(("HTTP/1.1 " + (known ? "200 OK" : "404 Not Found") + "\r\nContent-Type: text/plain; charset=utf-8\r\n"
                    + "Cache-Control: no-store\r\nContent-Length: " + body.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                out.write(body);
                out.flush();
            } catch (IOException e) {
                // The next visitor, or the end when the dialog closed the socket.
            }
        }
    }

    private static String lanAddress() {
        try {
            for (NetworkInterface network : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!network.isUp() || network.isLoopback() || network.isPointToPoint()) continue;
                for (InetAddress address : Collections.list(network.getInetAddresses())) {
                    if (address instanceof Inet4Address && address.isSiteLocalAddress()) return address.getHostAddress();
                }
            }
        } catch (IOException | RuntimeException e) {
            // No network.
        }
        return null;
    }

    private static Bitmap qr(String text) {
        try {
            BitMatrix matrix = new QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 360, 360);
            int size = matrix.getWidth();
            int[] pixels = new int[size * size];
            for (int y = 0; y < size; y++) for (int x = 0; x < size; x++) pixels[y * size + x] = matrix.get(x, y) ? Color.BLACK : Color.WHITE;
            return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888);
        } catch (Exception e) {
            return null;
        }
    }
}
