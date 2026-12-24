package app.yaiplayer.navi.ui;

import android.app.Activity;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import java.util.concurrent.atomic.AtomicReference;

import app.yaiplayer.navi.R;
import dev.jdtech.mpv.MPVLib;

/** libmpv surface for streams the default player does not open. */
public class MpvPlayerActivity extends Activity implements SurfaceHolder.Callback, MPVLib.EventObserver, HeldPlayer {
    private static final AtomicReference<MpvPlayerActivity> CURRENT = new AtomicReference<>();
    private String requestId;
    private String url;
    private long resumeMs;
    private boolean live;
    private boolean started;
    private boolean failed;
    private boolean ended;
    private long startedAt;
    private long position;
    private long duration;
    private boolean created;
    private boolean loaded;
    /** Warnings of the engine for the diagnostics log. Addresses never reach it. */
    private static final MPVLib.LogObserver LOG = (prefix, level, text) -> {
        if (level <= 40) android.util.Log.w("NaviMpv", prefix + ": " + text.trim().replaceAll("[a-z]+://\\S+", "[address]"));
    };
    private boolean paused;
    private Button playButton;
    private Surface pendingSurface;
    private View controls;
    private android.widget.TextView titleView;
    private View progress;
    private String zap;
    private boolean switchEngine;
    private int liveRetries;
    /** MPV_FORMAT_DOUBLE */
    private static final int FORMAT_DOUBLE = 5;
    private volatile double timePos;
    private volatile double length;
    /** The page is choosing the next stream. */
    private boolean waiting;
    private boolean timedOut;
    /** Between "loadfile" and its end. An end asked for by this screen says nothing about the next stream. */
    private boolean fileOpen;
    private int endsToSkip;
    private final Runnable giveUpWaiting = () -> {
        timedOut = true;
        finish();
    };
    private final android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable hideControls = () -> showControls(false);

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestId = getIntent().getStringExtra("requestId");
        url = getIntent().getStringExtra("url");
        resumeMs = Math.max(0, getIntent().getLongExtra("resumeMs", 0));
        live = getIntent().getBooleanExtra("live", false);
        if (url == null || url.isEmpty()) {
            failed = true;
            finish();
            return;
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        SurfaceView surface = new SurfaceView(this);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF040E0B);
        int surfaceId = View.generateViewId();
        surface.setId(surfaceId);
        root.addView(surface, new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        LinearLayout bar = controlBar(surfaceId);
        controls = bar;
        titleView = new android.widget.TextView(this);
        titleView.setText(getIntent().getStringExtra("title"));
        titleView.setTextColor(0xFFF2F7F5);
        titleView.setTextSize(20);
        titleView.setMaxLines(1);
        titleView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        titleView.setTypeface(getResources().getFont(R.font.onest_semibold));
        int inset = Math.round(20 * getResources().getDisplayMetrics().density);
        titleView.setPadding(inset, inset, inset, inset * 2);
        titleView.setBackgroundResource(R.drawable.navi_player_shade);
        root.addView(titleView, new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP));
        android.widget.ProgressBar spinner = new android.widget.ProgressBar(this);
        spinner.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(0xFF52DBC8));
        progress = spinner;
        root.addView(progress, new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        root.addView(bar, new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
        setContentView(root);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            getWindow().setDecorFitsSystemWindows(false);
            int pad = Math.round(8 * getResources().getDisplayMetrics().density);
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets safe = insets.getInsets(WindowInsets.Type.systemBars()
                    | WindowInsets.Type.displayCutout());
                bar.setPadding(pad + safe.left, pad, pad + safe.right, pad + safe.bottom);
                return insets;
            });
        }
        surface.setNextFocusUpId(playButton.getId());
        surface.setFocusable(true);
        surface.getHolder().addCallback(this);
        surface.requestFocus();
        surface.setOnClickListener(v -> showControls(controls.getVisibility() != View.VISIBLE));
        CURRENT.set(this);
        startEngine(0);
    }

    /**
     * libmpv answers from its own core, and that core can be busy opening a decoder just when the viewer
     * leaves. Everything after its start is asked for here, in order, so the screen never waits for it.
     */
    private static final java.util.concurrent.ExecutorService ENGINE = java.util.concurrent.Executors.newSingleThreadExecutor();
    private static volatile java.util.concurrent.Future<?> lastTeardown;

    private static void command(String[] words) {
        ENGINE.execute(() -> {
            try {
                MPVLib.command(words);
            } catch (Throwable ignored) {
                // The engine is gone.
            }
        });
    }

    private static void property(String name, String value) {
        ENGINE.execute(() -> {
            try {
                MPVLib.setPropertyString(name, value);
            } catch (Throwable ignored) {
                // The engine is gone.
            }
        });
    }

    /** The screen whose engine is running. Used on the main thread only. */
    private static MpvPlayerActivity engineOwner;

    /** Nothing this screen asks for later may reach the engine of the next one. */
    private void tearDown() {
        if (!created) return;
        snapshot();
        created = false;
        if (engineOwner == this) engineOwner = null;
        MPVLib.removeObserver(this);
        MPVLib.removeLogObserver(LOG);
        boolean attached = pendingSurface != null;
        lastTeardown = ENGINE.submit(() -> {
            try {
                // Without a file there is no decoder that losing the picture would open once more.
                MPVLib.command(new String[] {"stop"});
                if (attached) {
                    MPVLib.setPropertyString("vo", "null");
                    MPVLib.detachSurface();
                }
                android.util.Log.i("NaviMpv", "stopped");
                MPVLib.destroy();
                android.util.Log.i("NaviMpv", "closed");
            } catch (Throwable ignored) {
                // Already shut down.
            }
        });
    }

    /** One engine per app: the next one starts after the last one is gone. */
    private void startEngine(int tries) {
        if (isFinishing() || isDestroyed()) return;
        // The screen before this one may still be closing: Android tells it so only later.
        MpvPlayerActivity before = engineOwner;
        if (before != null && before != this) before.tearDown();
        java.util.concurrent.Future<?> last = lastTeardown;
        if (last != null && !last.isDone()) {
            if (tries < 160) {
                ui.postDelayed(() -> startEngine(tries + 1), 50);
                return;
            }
            android.util.Log.w("NaviMpv", "the last engine did not stop");
            failed = true;
            finish();
            return;
        }
        Bundle headers = getIntent().getBundleExtra("headers");
        try {
            MPVLib.create(this);
            MPVLib.setOptionString("profile", "fast"); // boxes have slow graphics
            MPVLib.setOptionString("vo", "gpu");
            MPVLib.setOptionString("gpu-context", "android");
            MPVLib.setOptionString("opengl-es", "yes");
            MPVLib.setOptionString("hwdec", "mediacodec-copy");
            MPVLib.setOptionString("ao", "audiotrack,opensles");
            MPVLib.setOptionString("force-window", "no");
            // Stays alive between a failed file and the next one, so the end is reported.
            MPVLib.setOptionString("idle", "yes");
            MPVLib.setOptionString("cache", "yes");
            MPVLib.setOptionString("network-timeout", "20");
            // Provider boxes often carry self-signed certificates.
            MPVLib.setOptionString("tls-verify", "no");
            String agent = headers == null ? null : headers.getString("user-agent");
            MPVLib.setOptionString("user-agent", agent == null || agent.isEmpty() ? "YAiPlayer Navi" : agent);
            MPVLib.init();
            created = true;
            engineOwner = this;
            applyHeaders(headers);
            MPVLib.addObserver(this);
            MPVLib.observeProperty("time-pos", FORMAT_DOUBLE);
            MPVLib.observeProperty("duration", FORMAT_DOUBLE);
            MPVLib.addLogObserver(LOG);
            attach(pendingSurface);
        } catch (Throwable error) {
            android.util.Log.w("NaviMpv", "start failed", error);
            failed = true;
            finish();
        }
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        pendingSurface = holder.getSurface();
        attach(pendingSurface);
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
        if (created) {
            property("android-surface-size", width + "x" + height);
        }
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        pendingSurface = null;
        if (!created) return;
        java.util.concurrent.Future<?> released = ENGINE.submit(() -> {
            MPVLib.setPropertyString("vid", "no");
            MPVLib.setPropertyString("vo", "null");
            MPVLib.setOptionString("force-window", "no");
            MPVLib.detachSurface();
        });
        try {
            // The surface goes away when this returns; a healthy engine lets go of it in a few milliseconds.
            released.get(1500, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            android.util.Log.w("NaviMpv", "the engine kept the surface");
        }
    }

    private LinearLayout controlBar(int surfaceId) {
        int pad = Math.round(8 * getResources().getDisplayMetrics().density);
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundResource(R.drawable.navi_glass_bar);
        bar.setPadding(pad, pad, pad, pad);
        bar.setFocusable(false);
        Button back = playerButton(R.string.mpv_back, surfaceId, v -> finish());
        playButton = playerButton(R.string.mpv_pause, surfaceId, v -> togglePause());
        Button rewind = playerButton(R.string.mpv_rewind, surfaceId, v -> seek(-10));
        Button forward = playerButton(R.string.mpv_forward, surfaceId, v -> seek(10));
        Button audio = playerButton(R.string.native_playback_audio, surfaceId, v -> nextTrack("audio"));
        Button subtitles = playerButton(R.string.native_playback_subtitles, surfaceId, v -> nextTrack("sub"));
        java.util.List<Button> all = new java.util.ArrayList<>(java.util.Arrays.asList(back, playButton));
        // A live channel has nowhere to seek.
        if (!live) all.addAll(java.util.Arrays.asList(rewind, forward));
        all.addAll(java.util.Arrays.asList(audio, subtitles));
        if (getCallingActivity() != null) {
            Button other = playerButton(R.string.engine_exo_short, surfaceId, v -> {
                if (waiting) return;
                switchEngine = true;
                EngineMemory.forget(this, EngineMemory.key(getIntent()));
                if (live && hold()) return;
                finish();
                overridePendingTransition(0, 0);
            });
            other.setContentDescription(getString(R.string.switch_to_exo));
            all.add(other);
        }
        Button[] row = all.toArray(new Button[0]);
        for (int i = 0; i < row.length; i++) {
            row[i].setNextFocusLeftId(row[Math.max(0, i - 1)].getId());
            row[i].setNextFocusRightId(row[Math.min(row.length - 1, i + 1)].getId());
            row[i].setNextFocusUpId(row[i].getId());
            bar.addView(row[i]);
        }
        return bar;
    }

    private Button playerButton(int label, int surfaceId, android.view.View.OnClickListener action) {
        Button button = new Button(this);
        button.setId(View.generateViewId());
        button.setText(label);
        button.setNextFocusDownId(surfaceId);
        button.setAllCaps(false);
        button.setFocusable(true);
        button.setClickable(true);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) button.setDefaultFocusHighlightEnabled(false);
        button.setTypeface(getResources().getFont(R.font.onest_semibold));
        int min = Math.round(48 * getResources().getDisplayMetrics().density);
        button.setMinHeight(min);
        button.setMinimumHeight(min);
        int side = Math.round(8 * getResources().getDisplayMetrics().density);
        button.setPadding(side, 0, side, 0);
        button.setBackgroundResource(R.drawable.navi_player_button);
        button.setTextColor(getResources().getColorStateList(R.color.navi_player_button_text, getTheme()));
        button.setOnClickListener(action);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        int gap = Math.round(6 * getResources().getDisplayMetrics().density);
        params.setMarginEnd(gap);
        button.setLayoutParams(params);
        return button;
    }

    /** The next sound or subtitle track of the file; subtitles also have "off". */
    private void nextTrack(String kind) {
        if (!created || !started) return;
        command(new String[] {"cycle", kind});
        ui.postDelayed(() -> {
            if (!created) return;
            ENGINE.execute(() -> {
                String chosen;
                try {
                    Integer id = MPVLib.getPropertyInt(kind.equals("audio") ? "aid" : "sid");
                    String base = kind.equals("audio") ? "current-tracks/audio/" : "current-tracks/sub/";
                    String name = MPVLib.getPropertyString(base + "title");
                    if (name == null || name.isEmpty()) name = MPVLib.getPropertyString(base + "lang");
                    chosen = id == null || id <= 0 ? null : name == null || name.isEmpty() ? String.valueOf(id) : name;
                } catch (Throwable ignored) {
                    return;
                }
                runOnUiThread(() -> {
                    if (!created) return;
                    String label = getString(kind.equals("audio") ? R.string.native_playback_audio : R.string.native_playback_subtitles);
                    android.widget.Toast.makeText(this, label + ": " + (chosen == null ? getString(R.string.track_off) : chosen),
                        android.widget.Toast.LENGTH_SHORT).show();
                });
            });
        }, 250);
        showControlsLonger();
    }

    private void togglePause() {
        if (!created) return;
        command(new String[] {"cycle", "pause"});
        paused = !paused;
        if (playButton != null) playButton.setText(paused ? R.string.mpv_play : R.string.mpv_pause);
    }

    private void applyHeaders(Bundle headers) {
        if (headers == null) return;
        for (String name : headers.keySet()) {
            String value = headers.getString(name);
            if (value == null || value.indexOf('\n') >= 0 || value.indexOf('\r') >= 0) continue;
            try {
                command(new String[] {"change-list", "http-header-fields", "append", name + ": " + value});
            } catch (Throwable ignored) {
                // Playback still starts. A portal that requires the header will fail on its own.
            }
        }
    }

    private void attach(Surface surface) {
        if (!created || surface == null) return;
        MPVLib.attachSurface(surface);
        MPVLib.setOptionString("force-window", "yes");
        if (!loaded) {
            // The picture output needs its surface before the first frame.
            loaded = true;
            load();
        } else {
            property("vo", "gpu");
            property("vid", "auto");
        }
    }

    private void load() {
        fileOpen = true;
        command(new String[] {"loadfile", url});
    }

    /** Stays open and black while the page picks the next stream. */
    private boolean hold() {
        if (!created || waiting || isFinishing() || getCallingActivity() == null) return false;
        if (!MainActivity.hold(this, requestId, result())) return false;
        waiting = true;
        ui.removeCallbacksAndMessages(null);
        ui.postDelayed(giveUpWaiting, 12_000);
        if (fileOpen) endsToSkip++;
        fileOpen = false;
        command(new String[] {"stop"});
        progress.setVisibility(View.VISIBLE);
        controls.setVisibility(View.GONE);
        return true;
    }

    @Override
    public boolean show(Intent next) {
        if (!waiting || !created || isFinishing() || next.getComponent() == null
            || !MpvPlayerActivity.class.getName().equals(next.getComponent().getClassName())) return false;
        waiting = false;
        ui.removeCallbacksAndMessages(null);
        setIntent(next);
        requestId = next.getStringExtra("requestId");
        url = next.getStringExtra("url");
        resumeMs = Math.max(0, next.getLongExtra("resumeMs", 0));
        live = next.getBooleanExtra("live", false);
        started = false;
        failed = false;
        ended = false;
        startedAt = 0;
        timePos = 0;
        length = 0;
        position = 0;
        duration = 0;
        liveRetries = 0;
        zap = null;
        switchEngine = false;
        titleView.setText(next.getStringExtra("title"));
        Bundle headers = next.getBundleExtra("headers");
        String agent = headers == null ? null : headers.getString("user-agent");
        property("user-agent", agent == null || agent.isEmpty() ? "YAiPlayer Navi" : agent);
        command(new String[] {"change-list", "http-header-fields", "clr", ""});
        applyHeaders(headers);
        if (paused) togglePause();
        showControls(true);
        load();
        return true;
    }

    @Override
    public void dismissHeld() {
        if (!waiting) return;
        waiting = false;
        if (!isFinishing()) finish();
        overridePendingTransition(0, 0);
    }

    /** Buttons and title hide by themselves while the picture plays. */
    private void showControls(boolean visible) {
        ui.removeCallbacks(hideControls);
        controls.setVisibility(visible ? View.VISIBLE : View.GONE);
        titleView.setVisibility(visible ? View.VISIBLE : View.GONE);
        if (visible) {
            playButton.requestFocus();
            ui.postDelayed(hideControls, 5_000);
        }
    }

    private void changeChannel(String direction) {
        if (waiting) {
            MainActivity.changeHeldChannel(this, direction);
            return;
        }
        zap = direction;
        if (hold()) return;
        finish();
        overridePendingTransition(0, 0);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
        if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE || code == KeyEvent.KEYCODE_MEDIA_STOP) {
            if (event.getAction() == KeyEvent.ACTION_UP) finish();
            return true;
        }
        if (!created || controls == null) return super.dispatchKeyEvent(event);
        boolean shown = controls.getVisibility() == View.VISIBLE;
        boolean first = down && event.getRepeatCount() == 0;
        if (live && first) {
            if (code == KeyEvent.KEYCODE_CHANNEL_UP || code == KeyEvent.KEYCODE_MEDIA_PREVIOUS
                || (!shown && code == KeyEvent.KEYCODE_DPAD_UP)) {
                changeChannel("up");
                return true;
            }
            if (code == KeyEvent.KEYCODE_CHANNEL_DOWN || code == KeyEvent.KEYCODE_MEDIA_NEXT
                || (!shown && code == KeyEvent.KEYCODE_DPAD_DOWN)) {
                changeChannel("down");
                return true;
            }
        }
        if (code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
            if (first) togglePause();
            return true;
        }
        if (!live && (code == KeyEvent.KEYCODE_MEDIA_REWIND || (!shown && code == KeyEvent.KEYCODE_DPAD_LEFT))) {
            if (down) seek(-10);
            return true;
        }
        if (!live && (code == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD || (!shown && code == KeyEvent.KEYCODE_DPAD_RIGHT))) {
            if (down) seek(10);
            return true;
        }
        if (!shown) {
            if (first) showControls(true);
            return true;
        }
        showControlsLonger();
        return super.dispatchKeyEvent(event);
    }

    private void showControlsLonger() {
        ui.removeCallbacks(hideControls);
        ui.postDelayed(hideControls, 5_000);
    }

    private void seek(int seconds) {
        command(new String[] {"seek", String.valueOf(seconds), "relative"});
    }

    @Override
    public void eventProperty(String property) {}

    @Override
    public void eventProperty(String property, long value) {}

    @Override
    public void eventProperty(String property, boolean value) {}

    @Override
    public void eventProperty(String property, double value) {
        if (property.equals("time-pos")) timePos = value;
        else if (property.equals("duration")) length = value;
    }

    @Override
    public void eventProperty(String property, String value) {}

    @Override
    public void event(int eventId) {
        android.util.Log.i("NaviMpv", "event " + eventId);
        if (!created) return;
        if (eventId == MPVLib.MPV_EVENT_FILE_LOADED) {
            runOnUiThread(() -> {
                if (!created || waiting) return;
                started = true;
                if (progress != null) progress.setVisibility(View.GONE);
                showControlsLonger();
                if (startedAt == 0) startedAt = System.currentTimeMillis();
                if (resumeMs > 0) command(new String[] {"seek", String.valueOf(resumeMs / 1000.0), "absolute"});
            });
        } else if (eventId == MPVLib.MPV_EVENT_END_FILE) {
            runOnUiThread(this::onFileEnded);
        } else if (eventId == MPVLib.MPV_EVENT_SHUTDOWN) {
            runOnUiThread(this::finish);
        }
    }

    /** A file that never loaded has failed; a film that ended is done; a live channel is opened again. */
    private void onFileEnded() {
        if (!created || isFinishing()) return;
        if (endsToSkip > 0) {
            endsToSkip--;
            return;
        }
        fileOpen = false;
        if (waiting) return;
        if (started && live && liveRetries < 5) {
            liveRetries++;
            if (progress != null) progress.setVisibility(View.VISIBLE);
            ui.postDelayed(() -> {
                if (created && !isFinishing() && !waiting) load();
            }, 700L * liveRetries);
            return;
        }
        if (started && !live) ended = true;
        else {
            failed = true;
            EngineMemory.forget(this, EngineMemory.key(getIntent()));
        }
        finish();
    }

    @Override
    public void finish() {
        ui.removeCallbacksAndMessages(null);
        if (waiting) {
            waiting = false;
            MainActivity.releaseHeld(this, !timedOut);
            setResult(RESULT_CANCELED, new Intent().putExtra("requestId", requestId));
            tearDown();
            super.finish();
            return;
        }
        setResult(RESULT_OK, result());
        // The sound stops with the press of Back, not when the animation is over.
        tearDown();
        super.finish();
    }

    private Intent result() {
        snapshot();
        long played = startedAt == 0 ? 0 : Math.max(0, System.currentTimeMillis() - startedAt);
        return new Intent()
            .putExtra("requestId", requestId)
            .putExtra("engine", "mpv")
            .putExtra("savedAt", System.currentTimeMillis())
            .putExtra("position", position)
            .putExtra("duration", duration)
            .putExtra("played", played)
            .putExtra("started", started)
            .putExtra("zap", zap)
            .putExtra("switchEngine", switchEngine)
            .putExtra("ended", ended && !live)
            .putExtra("failed", failed);
    }

    private void snapshot() {
        if (!created) return;
        position = Math.max(0, (long) (timePos * 1000));
        duration = Math.max(0, (long) (length * 1000));
    }

    /** Home or another app: the sound must not go on in the background. */
    @Override
    protected void onStop() {
        super.onStop();
        if (!isFinishing() && !isChangingConfigurations()) finish();
    }

    @Override
    protected void onDestroy() {
        CURRENT.compareAndSet(this, null);
        tearDown();
        super.onDestroy();
    }

    static boolean stop(String id) {
        MpvPlayerActivity activity = CURRENT.get();
        if (activity == null || !id.equals(activity.requestId)) return false;
        if (!activity.isFinishing()) activity.finish();
        return true;
    }

    public static Intent intent(Activity activity, String id, String url, String title, Bundle headers,
                                long resumeMs, boolean live) {
        return new Intent(activity, MpvPlayerActivity.class)
            .putExtra("requestId", id)
            .putExtra("url", url)
            .putExtra("title", title == null ? activity.getString(R.string.app_name) : title)
            .putExtra("resumeMs", resumeMs)
            .putExtra("live", live)
            .putExtra("headers", headers);
    }
}
