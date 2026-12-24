package app.yaiplayer.navi.ui;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import app.yaiplayer.navi.Prefs;
import app.yaiplayer.navi.R;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/** The one look both players share: a glass card at the bottom with the channel, its programme and the buttons. */
final class PlayerPanel extends FrameLayout {

    interface Host {
        void togglePlay();
        void seekBy(int seconds);
        void seekTo(long positionMs);
        long positionMs();
        long durationMs();
        void changeChannel(String direction);
        void chooseAudio(View anchor);
        void chooseSubtitles(View anchor);
        /** Null hides the button. */
        Runnable quality(View anchor);
        Runnable picture(View anchor);
        Runnable engine();
        void toggleMute();
        void openArchive();
        void leave();
    }

    private static final int HIDE_MS = 6000;
    private static final ExecutorService IMAGES = Executors.newSingleThreadExecutor();
    private static final OkHttpClient HTTP = new OkHttpClient.Builder().callTimeout(8, TimeUnit.SECONDS).build();

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Host host;
    private final boolean tv;
    private final float density;
    private final LinearLayout card;
    private final ImageView logo;
    private final TextView title;
    private final TextView programme;
    private final TextView clock;
    private final TextView status;
    private final TextView elapsed;
    private final TextView total;
    private final SeekBar bar;
    private final ImageButton back;
    private final ImageButton rewind;
    private final ImageButton down;
    private final ImageButton play;
    private final ImageButton up;
    private final ImageButton forward;
    private final ImageButton audio;
    private final ImageButton subtitles;
    private final ImageButton quality;
    private final ImageButton picture;
    private final ImageButton engine;
    private final ImageButton archive;
    private final ImageButton mute;
    private final TextView engineName;
    private final LinearLayout busy;
    private final TextView busyText;
    private String logoUrl;
    private boolean live;
    private boolean pinned;
    private boolean dragging;
    private long programmeStart;
    private long programmeEnd;

    private final Runnable hide = this::hide;
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            refresh();
            ui.postDelayed(this, 1000);
        }
    };
    private final Runnable ask = new Runnable() {
        @Override
        public void run() {
            MainActivity.nowPlaying(PlayerPanel.this::showProgramme);
            ui.postDelayed(this, isShown() && card.getVisibility() == VISIBLE ? 5_000 : 30_000);
        }
    };

    PlayerPanel(Activity activity, Host host, String engineLabel) {
        super(activity);
        this.host = host;
        density = getResources().getDisplayMetrics().density;
        tv = new Prefs(activity).useTvLayout(activity);
        setFocusable(false);

        busy = new LinearLayout(activity);
        busy.setOrientation(LinearLayout.VERTICAL);
        busy.setGravity(Gravity.CENTER);
        ProgressBar spinner = new ProgressBar(activity);
        spinner.setIndeterminateTintList(ColorStateList.valueOf(0xFF52DBC8));
        busy.addView(spinner, new LinearLayout.LayoutParams(dp(56), dp(56)));
        busyText = text(15, 0xFFDCEBE6, false);
        busyText.setPadding(0, dp(12), 0, 0);
        busyText.setShadowLayer(8, 0, 1, 0xCC000000);
        busy.addView(busyText);
        addView(busy, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        // Back is a finger's button; a remote has its own.
        back = button(R.drawable.native_back, R.string.native_playback_back, v -> host.leave());
        LayoutParams corner = new LayoutParams(dp(56), dp(56), Gravity.TOP | Gravity.START);
        corner.setMargins(dp(10), dp(10), 0, 0);
        addView(back, corner);

        FrameLayout shade = new FrameLayout(activity);
        shade.setBackgroundResource(R.drawable.player_shade_bottom);
        card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.player_card);
        card.setPadding(dp(tv ? 24 : 14), dp(tv ? 18 : 12), dp(tv ? 24 : 14), dp(tv ? 14 : 10));
        card.setClickable(true);

        LinearLayout head = row();
        logo = new ImageView(activity);
        logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        logo.setBackgroundResource(R.drawable.player_logo_box);
        logo.setPadding(dp(6), dp(6), dp(6), dp(6));
        logo.setVisibility(GONE);
        LinearLayout.LayoutParams logoSize = new LinearLayout.LayoutParams(dp(tv ? 84 : 64), dp(tv ? 60 : 48));
        logoSize.setMarginEnd(dp(14));
        head.addView(logo, logoSize);
        LinearLayout names = new LinearLayout(activity);
        names.setOrientation(LinearLayout.VERTICAL);
        title = text(tv ? 24 : 18, 0xFFF6FFFC, true);
        programme = text(tv ? 16 : 14, 0xFFA9C9C1, false);
        programme.setPadding(0, dp(3), 0, 0);
        names.addView(title);
        names.addView(programme);
        head.addView(names, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout side = new LinearLayout(activity);
        side.setOrientation(LinearLayout.VERTICAL);
        side.setGravity(Gravity.END);
        clock = text(tv ? 22 : 15, 0xFFF6FFFC, true);
        clock.setGravity(Gravity.END);
        clock.setEllipsize(null);
        status = text(12, 0xFF8FF3E4, true);
        status.setGravity(Gravity.CENTER);
        status.setBackgroundResource(R.drawable.player_chip);
        status.setPadding(dp(9), dp(3), dp(9), dp(3));
        side.addView(clock);
        LinearLayout.LayoutParams chip = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        chip.topMargin = dp(4);
        side.addView(status, chip);
        LinearLayout.LayoutParams sideSize = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        sideSize.setMarginStart(dp(12));
        head.addView(side, sideSize);
        card.addView(head);

        LinearLayout line = row();
        elapsed = text(13, 0xFFC7DAD4, true);
        total = text(13, 0xFFC7DAD4, true);
        bar = new SeekBar(activity);
        bar.setMax(1000);
        bar.setProgressDrawable(activity.getDrawable(R.drawable.player_progress));
        bar.setThumb(activity.getDrawable(R.drawable.player_thumb));
        bar.setSplitTrack(false);
        bar.setBackground(null);
        bar.setContentDescription(activity.getString(R.string.player_seek));
        bar.setPadding(dp(12), dp(8), dp(12), dp(8));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seek, int value, boolean byViewer) {
                if (!byViewer) return;
                long length = host.durationMs();
                if (length > 0) elapsed.setText(time(length * value / 1000));
            }

            @Override
            public void onStartTrackingTouch(SeekBar seek) {
                dragging = true;
                keep();
            }

            @Override
            public void onStopTrackingTouch(SeekBar seek) {
                dragging = false;
                long length = host.durationMs();
                if (length > 0) host.seekTo(length * seek.getProgress() / 1000);
                show(false);
            }
        });
        // The remote moves by ten seconds, not by a part of the whole film.
        bar.setOnKeyListener((view, code, event) -> {
            if (code != KeyEvent.KEYCODE_DPAD_LEFT && code != KeyEvent.KEYCODE_DPAD_RIGHT) return false;
            if (event.getAction() == KeyEvent.ACTION_DOWN) host.seekBy(code == KeyEvent.KEYCODE_DPAD_LEFT ? -10 : 10);
            return true;
        });
        line.addView(elapsed);
        line.addView(bar, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        line.addView(total);
        LinearLayout.LayoutParams lineSize = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        lineSize.topMargin = dp(tv ? 10 : 6);
        card.addView(line, lineSize);

        down = button(R.drawable.native_channel_down, R.string.channel_down, v -> host.changeChannel("down"));
        up = button(R.drawable.native_channel_up, R.string.channel_up, v -> host.changeChannel("up"));
        rewind = button(R.drawable.player_rewind, R.string.player_rewind, v -> host.seekBy(-10));
        forward = button(R.drawable.player_forward, R.string.player_forward, v -> host.seekBy(10));
        play = button(R.drawable.player_pause, R.string.player_play, v -> host.togglePlay());
        audio = button(R.drawable.player_audio, R.string.native_playback_audio, host::chooseAudio);
        subtitles = button(R.drawable.player_subtitles, R.string.native_playback_subtitles, host::chooseSubtitles);
        quality = button(R.drawable.player_quality, R.string.native_playback_quality, null);
        picture = button(R.drawable.player_picture, R.string.native_playback_picture, null);
        engine = button(R.drawable.player_engine, R.string.player_engine_title, null);
        archive = button(R.drawable.player_archive, R.string.player_archive, v -> host.openArchive());
        mute = button(R.drawable.player_volume, R.string.native_playback_mute, v -> host.toggleMute());
        engineName = text(12, 0xFFA9C9C1, true);
        engineName.setText(engineLabel);
        assign(quality, host.quality(quality));
        assign(picture, host.picture(picture));

        int main = dp(tv ? 72 : 60);
        int small = dp(tv ? 60 : 50);
        LinearLayout transport = row();
        transport.setGravity(Gravity.CENTER);
        for (ImageButton one : new ImageButton[] {down, rewind}) transport.addView(one, size(small));
        transport.addView(play, size(main));
        for (ImageButton one : new ImageButton[] {forward, up}) transport.addView(one, size(small));
        LinearLayout tools = row();
        tools.setGravity(tv ? Gravity.END | Gravity.CENTER_VERTICAL : Gravity.CENTER);
        for (ImageButton one : new ImageButton[] {archive, audio, subtitles, quality, picture, mute, engine}) tools.addView(one, size(small));
        tools.addView(engineName);
        if (tv) {
            LinearLayout buttons = row();
            buttons.addView(transport);
            buttons.addView(tools, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
            card.addView(buttons, top(6));
        } else {
            // A narrow screen: the tools go under the transport and scroll when they do not fit.
            card.addView(transport, top(2));
            android.widget.HorizontalScrollView scroll = new android.widget.HorizontalScrollView(activity);
            scroll.setHorizontalScrollBarEnabled(false);
            scroll.setFillViewport(true);
            scroll.addView(tools, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
            card.addView(scroll, top(0));
        }

        LayoutParams cardSize = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        int across = tv ? Edges.horizontal(activity) + dp(10) : dp(10);
        int along = tv ? Edges.vertical(activity) + dp(8) : dp(10);
        cardSize.setMargins(across, dp(48), across, along);
        shade.addView(card, cardSize);
        addView(shade, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
        if (tv) back.setVisibility(GONE);
        setOnApplyWindowInsetsListener((view, insets) -> {
            if (!tv && android.os.Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets safe = insets.getInsets(android.view.WindowInsets.Type.systemBars()
                    | android.view.WindowInsets.Type.displayCutout());
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            }
            return insets;
        });
    }

    /** A new stream on the same screen. */
    void open(String name, boolean isLive, String engineLabel) {
        live = isLive;
        title.setText(name == null ? "" : name);
        programme.setVisibility(GONE);
        programmeStart = programmeEnd = 0;
        logoUrl = null;
        logo.setVisibility(GONE);
        engineName.setText(engineLabel);
        int channel = live ? VISIBLE : GONE;
        down.setVisibility(channel);
        up.setVisibility(channel);
        archive.setVisibility(channel);
        rewind.setVisibility(live ? GONE : VISIBLE);
        forward.setVisibility(live ? GONE : VISIBLE);
        bar.setEnabled(!live);
        bar.setFocusable(!live);
        bar.getThumb().mutate().setAlpha(live ? 0 : 255);
        status.setVisibility(live ? VISIBLE : GONE);
        status.setText(R.string.player_live);
        assign(engine, host.engine());
        engine.setContentDescription(getContext().getString("MPV".equals(engineLabel) ? R.string.switch_to_exo : R.string.switch_to_mpv));
        engineName.setVisibility(VISIBLE);
        ui.removeCallbacks(ask);
        ui.postDelayed(ask, 350);
        busy(R.string.player_starting);
        show(true);
    }

    /** Zero: something plays. */
    void busy(int message) {
        ui.removeCallbacks(showBusy);
        if (message == 0) {
            busy.setVisibility(GONE);
            return;
        }
        busyText.setText(message);
        // A short refill is not worth a sign.
        ui.postDelayed(showBusy, 600);
    }

    private final Runnable showBusy = this::revealBusy;

    private void revealBusy() {
        busy.setVisibility(VISIBLE);
        placeBusy();
    }

    /** In the middle of the picture that the card leaves free. */
    private void placeBusy() {
        busy.setTranslationY(isUp() ? -card.getHeight() / 2f : 0);
    }

    /** False: no button had the remote's focus, now the main one has it. */
    boolean hasRemote() {
        if (card.hasFocus() || back.hasFocus()) return true;
        play.requestFocus();
        return false;
    }

    boolean isUp() {
        return card.getVisibility() == VISIBLE;
    }

    void show(boolean focusPlay) {
        boolean was = isUp();
        ((View) card.getParent()).setVisibility(VISIBLE);
        card.setVisibility(VISIBLE);
        if (!tv) back.setVisibility(VISIBLE);
        if (!was) {
            card.setAlpha(0f);
            card.setTranslationY(dp(18));
            card.animate().alpha(1f).translationY(0).setDuration(140).start();
        }
        refresh();
        ui.removeCallbacks(tick);
        ui.postDelayed(tick, 1000);
        if (!was || focusPlay) play.requestFocus();
        placeBusy();
        keep();
    }

    void hide() {
        if (pinned || dragging) return;
        ui.removeCallbacks(tick);
        ui.removeCallbacks(hide);
        card.setVisibility(GONE);
        ((View) card.getParent()).setVisibility(GONE);
        back.setVisibility(GONE);
        placeBusy();
    }

    void toggle() {
        if (isUp()) hide();
        else show(true);
    }

    /** The viewer is still at it. */
    void keep() {
        ui.removeCallbacks(hide);
        ui.postDelayed(hide, HIDE_MS);
    }

    /** An open menu or a pause keeps the card. */
    void pin(boolean on) {
        pinned = on;
        if (on) {
            show(false);
            ui.removeCallbacks(hide);
        } else keep();
    }

    void playing(boolean on) {
        play.setImageResource(on ? R.drawable.player_pause : R.drawable.player_play);
    }

    void muted(boolean on) {
        mute.setImageResource(on ? R.drawable.player_mute : R.drawable.player_volume);
        mute.setContentDescription(getContext().getString(on ? R.string.native_playback_unmute : R.string.native_playback_mute));
    }

    void tracks(boolean hasAudio, boolean hasSubtitles, boolean hasQuality) {
        audio.setEnabled(hasAudio);
        subtitles.setEnabled(hasSubtitles);
        quality.setEnabled(hasQuality);
    }

    void quality(int height) {
        if (height <= 0) return;
        status.setVisibility(VISIBLE);
        String size = height >= 2000 ? "4K" : height + "p";
        status.setText(live ? getContext().getString(R.string.player_live) + " · " + size : size);
    }

    void close() {
        ui.removeCallbacksAndMessages(null);
    }

    private void showProgramme(java.util.Map<?, ?> now) {
        if (now == null || !live) return;
        Object name = now.get("programme");
        if (name instanceof String && !((String) name).isEmpty()) {
            programme.setText(getContext().getString(R.string.player_now) + ": " + name);
            programme.setVisibility(VISIBLE);
        }
        programmeStart = clockTime(now.get("start"), 0);
        programmeEnd = clockTime(now.get("stop"), programmeStart);
        Object picture = now.get("logo");
        if (picture instanceof String && !picture.equals(logoUrl)) loadLogo((String) picture);
        refresh();
    }

    /** "21:30" of today, or of tomorrow when it is before the start. */
    private static long clockTime(Object value, long after) {
        if (!(value instanceof String) || !((String) value).matches("\\d{1,2}:\\d{2}")) return 0;
        String[] parts = ((String) value).split(":");
        java.util.Calendar at = java.util.Calendar.getInstance();
        long now = at.getTimeInMillis();
        at.set(java.util.Calendar.HOUR_OF_DAY, Integer.parseInt(parts[0]));
        at.set(java.util.Calendar.MINUTE, Integer.parseInt(parts[1]));
        at.set(java.util.Calendar.SECOND, 0);
        long day = 24 * 3600_000L;
        long result = at.getTimeInMillis();
        if (after == 0 && result > now + 60_000) result -= day;
        if (after > 0 && result <= after) result += day;
        return result;
    }

    private void loadLogo(String url) {
        logoUrl = url;
        if (!url.startsWith("http://") && !url.startsWith("https://")) return;
        IMAGES.execute(() -> {
            Bitmap bitmap = null;
            try (Response response = HTTP.newCall(new Request.Builder().url(url).build()).execute()) {
                if (response.isSuccessful() && response.body() != null && response.body().contentLength() < 3_000_000) {
                    byte[] bytes = response.body().bytes();
                    BitmapFactory.Options options = new BitmapFactory.Options();
                    options.inJustDecodeBounds = true;
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
                    options.inSampleSize = Math.max(1, Math.max(options.outWidth, options.outHeight) / 256);
                    options.inJustDecodeBounds = false;
                    bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
                }
            } catch (Exception ignored) {
                // No picture: the name is enough.
            }
            Bitmap ready = bitmap;
            ui.post(() -> {
                if (ready == null || !url.equals(logoUrl)) return;
                logo.setImageBitmap(ready);
                logo.setVisibility(VISIBLE);
            });
        });
    }

    private void refresh() {
        clock.setText(android.text.format.DateFormat.getTimeFormat(getContext()).format(new java.util.Date()));
        if (dragging) return;
        if (live) {
            long now = System.currentTimeMillis();
            boolean known = programmeEnd > programmeStart && programmeStart > 0 && now < programmeEnd;
            ((View) bar.getParent()).setVisibility(known ? VISIBLE : GONE);
            if (!known) return;
            java.text.DateFormat format = android.text.format.DateFormat.getTimeFormat(getContext());
            elapsed.setText(format.format(new java.util.Date(programmeStart)));
            total.setText(format.format(new java.util.Date(programmeEnd)));
            bar.setProgress((int) ((now - programmeStart) * 1000 / (programmeEnd - programmeStart)));
            return;
        }
        long length = host.durationMs();
        long at = host.positionMs();
        ((View) bar.getParent()).setVisibility(VISIBLE);
        elapsed.setText(time(at));
        total.setText(length > 0 ? time(length) : "--:--");
        bar.setProgress(length > 0 ? (int) (at * 1000 / length) : 0);
    }

    private static String time(long ms) {
        long seconds = Math.max(0, ms / 1000);
        return seconds >= 3600
            ? String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
            : String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60);
    }

    private static void assign(ImageButton button, Runnable action) {
        button.setVisibility(action == null ? GONE : VISIBLE);
        if (action != null) button.setOnClickListener(view -> action.run());
    }

    private ImageButton button(int icon, int label, OnClickListener action) {
        ImageButton button = new ImageButton(getContext());
        button.setId(View.generateViewId());
        button.setImageResource(icon);
        button.setImageTintList(getContext().getColorStateList(R.color.player_icon));
        button.setBackgroundResource(R.drawable.player_button);
        button.setContentDescription(getContext().getString(label));
        button.setScaleType(ImageView.ScaleType.CENTER);
        button.setPadding(0, 0, 0, 0);
        button.setDefaultFocusHighlightEnabled(false);
        button.setStateListAnimator(null);
        if (action != null) button.setOnClickListener(action);
        return button;
    }

    private TextView text(int size, int color, boolean strong) {
        Context context = getContext();
        TextView view = new TextView(context);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setTypeface(context.getResources().getFont(strong ? R.font.onest_semibold : R.font.onest_regular));
        view.setMaxLines(1);
        view.setEllipsize(TextUtils.TruncateAt.END);
        view.setIncludeFontPadding(false);
        return view;
    }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(getContext());
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    private LinearLayout.LayoutParams size(int side) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(side, side);
        params.setMarginEnd(dp(4));
        return params;
    }

    private LinearLayout.LayoutParams top(int margin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(margin);
        return params;
    }

    private int dp(int value) {
        return Math.round(value * density);
    }
}
