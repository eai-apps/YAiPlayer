package app.yaiplayer.navi.ui;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Streams whose sound or picture ExoPlayer cannot decode: next time they open in MPV at once. */
final class EngineMemory {
    private static final String KEY = "mpv-streams";
    private static final int LIMIT = 400;

    private EngineMemory() {}

    /** Host and name only: portal links change with every start. */
    static String key(String url, String title) {
        String host = url == null ? null : Uri.parse(url).getHost();
        return host == null || title == null || title.isEmpty() ? null : Integer.toHexString((host + "|" + title).hashCode());
    }

    static String key(Intent intent) {
        return key(intent.getStringExtra("url"), intent.getStringExtra("title"));
    }

    static boolean needsMpv(Context context, String key) {
        return key != null && read(context).contains(key);
    }

    static void remember(Context context, String key) {
        if (key == null) return;
        List<String> known = read(context);
        known.remove(key);
        known.add(key);
        while (known.size() > LIMIT) known.remove(0);
        write(context, known);
    }

    static void forget(Context context, String key) {
        List<String> known = read(context);
        if (key != null && known.remove(key)) write(context, known);
    }

    private static List<String> read(Context context) {
        String saved = preferences(context).getString(KEY, "");
        return saved.isEmpty() ? new ArrayList<>() : new ArrayList<>(Arrays.asList(saved.split(",")));
    }

    private static void write(Context context, List<String> known) {
        preferences(context).edit().putString(KEY, String.join(",", known)).apply();
    }

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences("navi-engines", Context.MODE_PRIVATE);
    }
}
