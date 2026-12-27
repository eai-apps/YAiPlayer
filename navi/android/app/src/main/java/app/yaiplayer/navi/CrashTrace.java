package app.yaiplayer.navi;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.util.Log;

import app.yaiplayer.navi.ui.MpvPlayerActivity;
import app.yaiplayer.navi.ui.NativePlayerActivity;
import app.yaiplayer.navi.ui.NaviLog;

/**
 * Why the app was gone the last time, for the error report. A Java crash leaves its stack; a native one
 * (a decoder, the system short of memory) leaves only the mark that a player was on the screen.
 */
final class CrashTrace {
    private CrashTrace() {}

    static void install(Application app) {
        final SharedPreferences saved = app.getSharedPreferences("navi-crash", Context.MODE_PRIVATE);
        String stack = saved.getString("stack", null);
        String player = saved.getString("player", null);
        if (stack != null) for (String line : stack.split("\n")) NaviLog.add("last crash: " + line);
        if (player != null) NaviLog.add("the app ended while playing in " + player);
        saved.edit().remove("stack").remove("player").apply();

        final Thread.UncaughtExceptionHandler next = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            String[] lines = Log.getStackTraceString(error).split("\n");
            StringBuilder head = new StringBuilder(thread.getName());
            for (int i = 0; i < lines.length && i < 30; i++) head.append('\n').append(lines[i]);
            saved.edit().putString("stack", head.toString()).commit();
            if (next != null) next.uncaughtException(thread, error);
        });

        app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityResumed(Activity activity) {
                if (activity instanceof NativePlayerActivity) saved.edit().putString("player", "ExoPlayer").commit();
                else if (activity instanceof MpvPlayerActivity) saved.edit().putString("player", "MPV").commit();
            }

            @Override public void onActivityPaused(Activity activity) {
                if (activity instanceof NativePlayerActivity || activity instanceof MpvPlayerActivity) saved.edit().remove("player").commit();
            }

            @Override public void onActivityCreated(Activity activity, Bundle state) {}
            @Override public void onActivityStarted(Activity activity) {}
            @Override public void onActivityStopped(Activity activity) {}
            @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) {}
            @Override public void onActivityDestroyed(Activity activity) {}
        });
    }
}
