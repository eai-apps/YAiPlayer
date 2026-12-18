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
public class MpvPlayerActivity extends Activity implements SurfaceHolder.Callback, MPVLib.EventObserver {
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
    private boolean paused;
    private Button playButton;
    private Surface pendingSurface;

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
        surface.setOnClickListener(v -> togglePause());
        CURRENT.set(this);
        try {
            MPVLib.create(this);
            MPVLib.setOptionString("force-window", "yes");
            MPVLib.setOptionString("hwdec", "auto");
            Bundle headers = getIntent().getBundleExtra("headers");
            String agent = headers == null ? null : headers.getString("user-agent");
            MPVLib.setOptionString("user-agent", agent == null || agent.isEmpty() ? "YAiPlayer Navi" : agent);
            MPVLib.init();
            created = true;
            applyHeaders(headers);
            attach(pendingSurface);
            MPVLib.addObserver(this);
            MPVLib.command(new String[] {"loadfile", url});
        } catch (Throwable error) {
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
        pendingSurface = holder.getSurface();
        attach(pendingSurface);
        if (created) {
            MPVLib.setPropertyString("android-surface-size", width + "x" + height);
        }
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        pendingSurface = null;
        if (created) MPVLib.setPropertyString("vo", "null");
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
        Button[] row = { back, playButton, rewind, forward };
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

    private void togglePause() {
        if (!created) return;
        MPVLib.command(new String[] {"cycle", "pause"});
        paused = !paused;
        if (playButton != null) playButton.setText(paused ? R.string.mpv_play : R.string.mpv_pause);
    }

    private void applyHeaders(Bundle headers) {
        if (headers == null) return;
        for (String name : headers.keySet()) {
            String value = headers.getString(name);
            if (value == null || value.indexOf('\n') >= 0 || value.indexOf('\r') >= 0) continue;
            try {
                MPVLib.command(new String[] {"change-list", "http-header-fields", "append", name + ": " + value});
            } catch (Throwable ignored) {
                // Playback still starts. A portal that requires the header will fail on its own.
            }
        }
    }

    private void attach(Surface surface) {
        if (created && surface != null) MPVLib.attachSurface(surface);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE) {
            finish();
            return true;
        }
        if (!created) return super.onKeyDown(keyCode, event);
        boolean onSurface = !(getCurrentFocus() instanceof Button);
        if (onSurface && keyCode == KeyEvent.KEYCODE_DPAD_UP && playButton != null) {
            playButton.requestFocus();
            return true;
        }
        if (!onSurface) return super.onKeyDown(keyCode, event);
        if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER
            || keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
            togglePause();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_MEDIA_REWIND) {
            seek(-10);
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT || keyCode == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) {
            seek(10);
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    private void seek(int seconds) {
        MPVLib.command(new String[] {"seek", String.valueOf(seconds), "relative"});
    }

    @Override
    public void eventProperty(String property) {}

    @Override
    public void eventProperty(String property, long value) {}

    @Override
    public void eventProperty(String property, boolean value) {}

    @Override
    public void eventProperty(String property, double value) {}

    @Override
    public void eventProperty(String property, String value) {}

    @Override
    public void event(int eventId) {
        if (!created) return;
        if (eventId == MPVLib.MPV_EVENT_FILE_LOADED) {
            runOnUiThread(() -> {
                if (!created) return;
                started = true;
                if (startedAt == 0) startedAt = System.currentTimeMillis();
                if (resumeMs > 0) MPVLib.command(new String[] {"seek", String.valueOf(resumeMs / 1000.0), "absolute"});
            });
        } else if (eventId == MPVLib.MPV_EVENT_END_FILE) {
            ended = true;
        } else if (eventId == MPVLib.MPV_EVENT_SHUTDOWN) {
            runOnUiThread(this::finish);
        }
    }

    @Override
    public void finish() {
        snapshot();
        long played = startedAt == 0 ? 0 : Math.max(0, System.currentTimeMillis() - startedAt);
        setResult(RESULT_OK, new Intent()
            .putExtra("savedAt", System.currentTimeMillis())
            .putExtra("position", position)
            .putExtra("duration", duration)
            .putExtra("played", played)
            .putExtra("started", started)
            .putExtra("ended", ended && !live)
            .putExtra("failed", failed));
        super.finish();
    }

    private void snapshot() {
        if (!created) return;
        try {
            Double time = MPVLib.getPropertyDouble("time-pos");
            Double length = MPVLib.getPropertyDouble("duration");
            if (time != null) position = Math.max(0, (long) (time * 1000));
            if (length != null) duration = Math.max(0, (long) (length * 1000));
        } catch (Throwable ignored) {
            // The file may already be gone.
        }
    }

    @Override
    protected void onDestroy() {
        CURRENT.compareAndSet(this, null);
        if (created) {
            try {
                MPVLib.removeObserver(this);
                MPVLib.destroy();
            } catch (Throwable ignored) {
                // Already shut down.
            }
            created = false;
        }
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
