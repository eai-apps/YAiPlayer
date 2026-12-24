package app.yaiplayer.navi.update;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import app.yaiplayer.navi.NaviConfig;
import app.yaiplayer.navi.R;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/** Checks the fixed manifest, verifies the file, and installs it over this build. */
public final class NaviUpdates {
    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .followRedirects(true)
        .build();
    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final String PREFS = "navi-update";
    private static final String INSTALL_STATUS = "app.yaiplayer.navi.INSTALL_STATUS";
    private static boolean busy;
    /** The update the viewer accepted before Android asked to allow installs. */
    private static Manifest waitingForPermission;

    private NaviUpdates() {}

    public static void schedule(Activity activity) {
        // What the last update left behind: the file is as large as the app.
        File old = new File(activity.getCacheDir(), NaviConfig.APK_FILE_NAME);
        if (!busy && old.exists()) old.delete();
        // Every start asks: the viewer is told about a new version when the app opens.
        MAIN.postDelayed(() -> check(activity, false, true), 4000);
    }

    /** Buttons of the page: "check", "download", and "shown" once its offer is on the screen. */
    public static void fromPage(Activity activity, String action) {
        if ("check".equals(action)) check(activity, true);
        else if ("download".equals(action) && found != null && !downloading) download(activity, found);
        else if ("shown".equals(action)) MAIN.removeCallbacks(ownOffer);
        else if ("state".equals(action)) publish(activity, found == null ? "idle" : "available", found, 0, null, false);
    }

    private static Manifest found;
    private static boolean downloading;
    private static Runnable ownOffer = () -> {};
    private static java.lang.ref.WeakReference<Activity> page = new java.lang.ref.WeakReference<>(null);

    /** Tells the page. False when there is no page to show it, as in the device settings. */
    private static boolean publish(Activity activity, String status, Manifest manifest, int percent, String error, boolean offer) {
        if (!(activity instanceof app.yaiplayer.navi.ui.MainActivity)) return false;
        page = new java.lang.ref.WeakReference<>(activity);
        try {
            JSONObject state = new JSONObject().put("status", status).put("offer", offer)
                .put("percent", percent);
            if (manifest != null) state.put("latestVersion", manifest.versionName).put("notes", manifest.raw);
            if (error != null) state.put("error", error);
            return ((app.yaiplayer.navi.ui.MainActivity) activity).publishUpdate(state.toString());
        } catch (org.json.JSONException e) {
            return false;
        }
    }

    private static void publishLater(String status, Manifest manifest, String error) {
        MAIN.post(() -> {
            Activity activity = page.get();
            if (activity != null && !activity.isDestroyed()) publish(activity, status, manifest, 0, error, false);
        });
    }

    /** Back from the "allow installs" screen: go on with the update the viewer already accepted. */
    public static void resumed(Activity activity) {
        Manifest manifest = waitingForPermission;
        // A box is seldom restarted: look again when the viewer comes back to the app.
        if (manifest == null) check(activity, false);
        if (manifest == null) return;
        waitingForPermission = null;
        if (!canInstall(activity)) return;
        download(activity, manifest);
    }

    public static void check(Activity activity, boolean manual) {
        check(activity, manual, manual);
    }

    private static void check(Activity activity, boolean manual, boolean now) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        long last = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong("checkedAt", 0);
        if (downloading || (!manual && waitingForPermission != null)) return;
        if (!now && System.currentTimeMillis() - last < NaviConfig.UPDATE_INTERVAL_MS) return;
        if (busy) {
            if (manual && !inPage(activity)) toast(activity, activity.getString(R.string.update_busy));
            return;
        }
        busy = true;
        if (manual) publish(activity, "checking", null, 0, null, false);
        int installed = installedCode(activity);
        EXECUTOR.execute(() -> {
            try {
                Manifest manifest = fetchManifest(activity);
                activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putLong("checkedAt", System.currentTimeMillis()).apply();
                if (manifest.versionCode <= installed) {
                    busy = false;
                    found = null;
                    MAIN.post(() -> {
                        boolean told = publish(activity, "not-available", manifest, 0, null, false);
                        if (manual && !told) toast(activity, activity.getString(R.string.update_none, manifest.versionName));
                    });
                    return;
                }
                MAIN.post(() -> {
                    busy = false;
                    if (activity.isFinishing() || activity.isDestroyed()) return;
                    found = manifest;
                    tell(activity, manifest, !manual, 0);
                });
            } catch (Exception e) {
                busy = false;
                if (!manual) return;
                String error = activity.getString(R.string.update_error);
                MAIN.post(() -> {
                    if (!publish(activity, "error", null, 0, error, false)) toast(activity, error);
                });
            }
        });
    }

    /** The page shows the offer; without a page that answers, Android's own dialog does. */
    private static void tell(Activity activity, Manifest manifest, boolean offer, int tries) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        if (publish(activity, "available", manifest, 0, null, offer)) {
            if (!offer) return;
            MAIN.removeCallbacks(ownOffer);
            ownOffer = () -> {
                if (!activity.isFinishing() && !activity.isDestroyed()) offer(activity, manifest);
            };
            MAIN.postDelayed(ownOffer, 6000);
        } else if (inPage(activity) && tries < 15) {
            MAIN.postDelayed(() -> tell(activity, manifest, offer, tries + 1), 1000);
        } else {
            offer(activity, manifest);
        }
    }

    private static void offer(Activity activity, Manifest manifest) {
        new AlertDialog.Builder(activity)
            .setTitle(activity.getString(R.string.update_title, manifest.versionName))
            .setMessage(manifest.notes)
            .setPositiveButton(R.string.update_action, (dialog, which) -> download(activity, manifest))
            .setNegativeButton(R.string.update_later, null)
            .show();
    }

    private static void download(Activity activity, Manifest manifest) {
        if (!canInstall(activity)) {
            explainPermission(activity, manifest);
            return;
        }
        downloading = true;
        if (publish(activity, "downloading", manifest, 0, null, false)) {
            fetch(activity, manifest, percent -> publish(activity, "downloading", manifest, percent, null, false), message -> {
                if (message == 0) publish(activity, "downloaded", manifest, 100, null, false);
                else publish(activity, "error", manifest, 0, activity.getString(message), false);
            });
            return;
        }
        android.widget.ProgressBar bar = new android.widget.ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setProgressTintList(android.content.res.ColorStateList.valueOf(0xFF52DBC8));
        int pad = Math.round(24 * activity.getResources().getDisplayMetrics().density);
        android.widget.FrameLayout frame = new android.widget.FrameLayout(activity);
        frame.setPadding(pad, pad, pad, pad);
        frame.addView(bar);
        AlertDialog progress = new AlertDialog.Builder(activity)
            .setTitle(R.string.update_downloading)
            .setView(frame)
            .setCancelable(false)
            .show();
        fetch(activity, manifest, bar::setProgress, message -> {
            if (!activity.isFinishing() && !activity.isDestroyed()) progress.dismiss();
            if (message != 0) toast(activity, activity.getString(message));
        });
    }

    /** Downloads, checks the sum and hands the file to Android. Both callbacks run on the main thread. */
    private static void fetch(Activity activity, Manifest manifest, java.util.function.IntConsumer onPercent,
                              java.util.function.IntConsumer onDone) {
        int[] last = {-1};
        EXECUTOR.execute(() -> {
            File file = new File(activity.getCacheDir(), NaviConfig.APK_FILE_NAME);
            int failure = 0;
            try {
                downloadVerified(manifest, file, percent -> {
                    if (percent == last[0]) return;
                    last[0] = percent;
                    MAIN.post(() -> onPercent.accept(percent));
                });
            } catch (Exception e) {
                file.delete();
                failure = R.string.update_verify_failed;
            }
            if (failure == 0) {
                try {
                    install(activity.getApplicationContext(), file);
                } catch (Exception e) {
                    failure = R.string.update_install_failed;
                }
            }
            int message = failure;
            MAIN.post(() -> {
                downloading = false;
                onDone.accept(message);
            });
        });
    }

    private static boolean inPage(Activity activity) {
        return activity instanceof app.yaiplayer.navi.ui.MainActivity;
    }

    static void downloadVerified(Manifest manifest, File file, java.util.function.IntConsumer onPercent) throws Exception {
        Request request = new Request.Builder().url(manifest.apkUrl).build();
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (Response response = HTTP.newCall(request).execute()) {
            if (!response.isSuccessful() || response.body() == null) throw new IOException("download");
            try (InputStream in = response.body().byteStream(); OutputStream out = new java.io.FileOutputStream(file)) {
                byte[] buffer = new byte[8192];
                long total = 0;
                int read;
                while ((read = in.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                    digest.update(buffer, 0, read);
                    total += read;
                    if (manifest.size > 0) onPercent.accept((int) Math.min(100, total * 100 / manifest.size));
                }
                if (manifest.size > 0 && total != manifest.size) throw new IOException("size");
            }
        }
        String got = hex(digest.digest());
        if (!got.equals(manifest.sha256)) throw new IOException("sha256");
    }

    private static File lastFile;

    /** Android's ordinary install window with the downloaded file. */
    private static boolean openInstaller(Context context) {
        File file = lastFile;
        if (file == null || !file.isFile()) return false;
        try {
            Uri uri = androidx.core.content.FileProvider.getUriForFile(context, context.getPackageName() + ".updates", file);
            context.startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION));
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** These phones turn away an update that an app installs over itself; their own window accepts the same file. */
    private static boolean needsWindow() {
        return Build.MANUFACTURER.matches("(?i)xiaomi|redmi|poco");
    }

    private static void install(Context context, File file) throws IOException {
        lastFile = file;
        if (needsWindow() && openInstaller(context)) return;
        listenForStatus(context);
        PackageInstaller installer = context.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(context.getPackageName());
        if (Build.VERSION.SDK_INT >= 31) {
            // Android still asks the first time; later updates may go without a question.
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
        }
        int sessionId = installer.createSession(params);
        try (PackageInstaller.Session session = installer.openSession(sessionId)) {
            try (InputStream in = new FileInputStream(file);
                 OutputStream out = session.openWrite("navi", 0, file.length())) {
                byte[] buffer = new byte[65536];
                int read;
                while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
                session.fsync(out);
            }
            // Mutable: Android puts the status and its own confirmation screen into this intent.
            int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
            PendingIntent status = PendingIntent.getBroadcast(context, sessionId,
                new Intent(INSTALL_STATUS).setPackage(context.getPackageName()), flags);
            session.commit(status.getIntentSender());
        }
    }

    private static boolean listening;

    private static void listenForStatus(Context context) {
        if (listening) return;
        listening = true;
        android.content.BroadcastReceiver receiver = new android.content.BroadcastReceiver() {
            @Override
            public void onReceive(Context received, Intent intent) {
                int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
                if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                    Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                    if (confirm == null) return;
                    try {
                        received.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                        return;
                    } catch (RuntimeException e) {
                        status = PackageInstaller.STATUS_FAILURE;
                    }
                }
                if (status != PackageInstaller.STATUS_SUCCESS && status != PackageInstaller.STATUS_FAILURE_ABORTED
                    && openInstaller(received)) return;
                if (status == PackageInstaller.STATUS_FAILURE_ABORTED) publishLater("available", found, null);
                else if (status != PackageInstaller.STATUS_SUCCESS)
                    publishLater("error", found, received.getString(R.string.update_install_failed));
                if (status != PackageInstaller.STATUS_SUCCESS && status != PackageInstaller.STATUS_FAILURE_ABORTED) {
                    Toast.makeText(received, R.string.update_install_failed, Toast.LENGTH_LONG).show();
                }
            }
        };
        android.content.IntentFilter filter = new android.content.IntentFilter(INSTALL_STATUS);
        if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
        else context.registerReceiver(receiver, filter);
    }

    private static boolean canInstall(Activity activity) {
        if (Build.VERSION.SDK_INT < 26) return true;
        return activity.getPackageManager().canRequestPackageInstalls();
    }

    private static void explainPermission(Activity activity, Manifest manifest) {
        new AlertDialog.Builder(activity)
            .setTitle(R.string.update_permission_title)
            .setMessage(R.string.update_permission_body)
            .setPositiveButton(R.string.update_permission_open, (dialog, which) -> {
                Intent intent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + activity.getPackageName()));
                try {
                    waitingForPermission = manifest;
                    activity.startActivity(intent);
                } catch (Exception e) {
                    toast(activity, activity.getString(R.string.update_permission_missing));
                }
            })
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    static Manifest fetchManifest(Activity activity) throws Exception {
        // The app's own private setting; only the update check on the emulator writes it.
        String url = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("manifest", NaviConfig.UPDATE_MANIFEST_URL);
        Request request = new Request.Builder().url(url).build();
        try (Response response = HTTP.newCall(request).execute()) {
            if (!response.isSuccessful() || response.body() == null) throw new IOException("manifest");
            return parse(response.body().string(), url, activity);
        }
    }

    static Manifest parse(String json, String manifestUrl, Activity activity) throws Exception {
        JSONObject object = new JSONObject(json);
        String file = object.optString("file", "");
        if (!NaviConfig.APK_FILE_NAME.equals(file)) throw new IOException("file");
        String sha = object.optString("sha256", "").toLowerCase(Locale.ROOT);
        if (!sha.matches("[0-9a-f]{64}")) throw new IOException("sha");
        int code = object.getInt("versionCode");
        String name = object.optString("versionName", String.valueOf(code));
        long size = object.optLong("size", 0);
        String notes = notes(object, activity);
        String apkUrl = manifestUrl.substring(0, manifestUrl.lastIndexOf('/') + 1) + NaviConfig.APK_FILE_NAME;
        return new Manifest(code, name, sha, size, notes, apkUrl,
            new JSONObject().putOpt("added", object.optJSONArray("added")).putOpt("changed", object.optJSONArray("changed"))
                .putOpt("fixed", object.optJSONArray("fixed")));
    }

    private static String notes(JSONObject object, Activity activity) {
        StringBuilder out = new StringBuilder();
        append(out, activity.getString(R.string.update_added), object.optJSONArray("added"));
        append(out, activity.getString(R.string.update_fixed), object.optJSONArray("fixed"));
        return out.length() == 0 ? "" : out.toString().trim();
    }

    private static void append(StringBuilder out, String title, JSONArray items) {
        if (items == null || items.length() == 0) return;
        if (out.length() > 0) out.append("\n\n");
        out.append(title).append('\n');
        for (int i = 0; i < items.length(); i++) {
            String line = items.optString(i, "").trim();
            if (!line.isEmpty()) out.append("• ").append(line).append('\n');
        }
    }

    private static int installedCode(Context context) {
        try {
            return context.getPackageManager().getPackageInfo(context.getPackageName(), 0).versionCode;
        } catch (Exception e) {
            return 0;
        }
    }

    private static void toast(Activity activity, String text) {
        MAIN.post(() -> {
            if (!activity.isFinishing() && !activity.isDestroyed()) Toast.makeText(activity, text, Toast.LENGTH_LONG).show();
        });
    }

    private static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) out.append(String.format(Locale.ROOT, "%02x", value));
        return out.toString();
    }

    static final class Manifest {
        final int versionCode;
        final String versionName;
        final String sha256;
        final long size;
        final String notes;
        final String apkUrl;
        /** The notes as they came, for the page. */
        final JSONObject raw;

        Manifest(int versionCode, String versionName, String sha256, long size, String notes, String apkUrl, JSONObject raw) {
            this.raw = raw;
            this.versionCode = versionCode;
            this.versionName = versionName;
            this.sha256 = sha256;
            this.size = size;
            this.notes = notes;
            this.apkUrl = apkUrl;
        }
    }
}
