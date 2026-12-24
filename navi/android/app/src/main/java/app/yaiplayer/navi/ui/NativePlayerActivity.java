package app.yaiplayer.navi.ui;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.WindowManager;

import androidx.annotation.OptIn;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.ForwardingPlayer;
import androidx.media3.common.ForwardingSimpleBasePlayer;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.TrackSelectionParameters;
import androidx.media3.common.Tracks;
import androidx.media3.common.util.Log;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.okhttp.OkHttpDataSource;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.analytics.PlaybackStats;
import androidx.media3.exoplayer.analytics.PlaybackStatsListener;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.exoplayer.source.UnrecognizedInputFormatException;
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy;
import androidx.media3.session.MediaSession;
import androidx.media3.session.SessionCommands;

import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;

import app.yaiplayer.navi.R;

import java.util.UUID;
import java.lang.ref.WeakReference;

import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;

@OptIn(markerClass = UnstableApi.class)
public final class NativePlayerActivity extends Activity implements HeldPlayer {
    private static WeakReference<NativePlayerActivity> current = new WeakReference<>(null);
    private static String checkpointId;
    private static Intent pausedCheckpoint;
    private ExoPlayer player;
    private MediaSession mediaSession;
    private NativePlayerView view;
    private NativePlayerControls controls;
    private PlayerPanel panel;
    private long startSince;
    private int lastFrames;
    private long frozenSince;
    private long stalledSince;
    private float nativeVolume;
    private float audibleVolume;
    private PlaybackStatsListener stats;
    private HttpUrl stream;
    private volatile boolean retryNeedsFreshLink;
    private OkHttpClient httpClient;
    private boolean live;
    private NativePlaybackRequest.TemporaryEntry temporaryEntry;
    private boolean hls;
    private boolean autoplay = true;
    private boolean failed;
    private boolean switchEngine;
    private String zap;
    private int liveRetries;
    private long playingSince;
    private boolean ended;
    private boolean started;
    private boolean positionVerified;
    private boolean canSnapshotCurrentPlayer;
    private boolean preserveSavedPosition;
    private long position;
    private long duration;
    private long played;
    private long initialSeek;
    private boolean seedCaptions;
    private TrackSelectionParameters trackPreferences;
    private String requestId;
    private final Handler checkpointHandler = new Handler(Looper.getMainLooper());
    /** The page is choosing the next stream; this screen waits for it with the picture off. */
    private boolean waiting;
    private boolean timedOut;
    private boolean firstFrame;
    private long outputSince;
    private final Runnable giveUpWaiting = () -> {
        timedOut = true;
        finish();
    };
    private final Runnable watchOutput = this::checkOutput;
    private final Runnable cacheCheckpoint = new Runnable() {
        @Override
        public void run() {
            if (player == null || isFinishing() || !ownsCheckpoint()) return;
            pausedCheckpoint = playbackResult();
            checkpointHandler.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle savedState) {
        super.onCreate(savedState);
        current = new WeakReference<>(this);
        if (!readStream()) {
            finish();
            return;
        }
        setContentView(R.layout.activity_native_player);
        view = findViewById(R.id.native_player);
        if (savedState != null) view.setPictureMode(savedState.getInt("pictureMode"));
        panel = new PlayerPanel(this, panelHost, getString(R.string.engine_exo_short));
        ((android.view.ViewGroup) findViewById(R.id.native_root)).addView(panel);
        controls = new NativePlayerControls(this, view, panel);
        view.setOnClickListener(picture -> panel.toggle());
        readRequest();
        if (savedState != null) {
            nativeVolume = savedState.getFloat("volume", nativeVolume);
            position = savedState.getLong("position");
            duration = savedState.getLong("duration");
            positionVerified = savedState.getBoolean("positionVerified");
            started = savedState.getBoolean("started");
            played = savedState.getLong("played");
            failed = savedState.getBoolean("failed");
            hls = savedState.getBoolean("hls", hls);
            autoplay = savedState.getBoolean("playWhenReady");
            seedCaptions = savedState.getBoolean("seedCaptions", seedCaptions);
            Bundle tracks = savedState.getBundle("trackPreferences");
            if (tracks != null) trackPreferences = TrackSelectionParameters.fromBundle(tracks);
            if (live && getIntent().getBooleanExtra("requiresFreshStreamUrl", false)) {
                // A recreated activity cannot reuse the portal lease from its intent.
                finish();
                return;
            }
        }
        panel.muted(nativeVolume == 0f);
        panel.open(getIntent().getStringExtra("title"), live, getString(R.string.engine_exo_short));
    }

    private boolean readStream() {
        requestId = getIntent().getStringExtra("requestId");
        if (requestId == null || !requestId.equals(checkpointId)) pausedCheckpoint = null;
        checkpointId = requestId;
        String url = getIntent().getStringExtra("url");
        stream = url == null ? null : HttpUrl.parse(url);
        return stream != null;
    }

    private void readRequest() {
        nativeVolume = getIntent().getFloatExtra("volume", 1f);
        audibleVolume = nativeVolume > 0f ? nativeVolume : getIntent().getFloatExtra("audibleVolume", 0.5f);
        if (audibleVolume == 0f) audibleVolume = 0.5f;
        live = getIntent().getBooleanExtra("live", false);
        hls = getIntent().getBooleanExtra("hls", false);
        seedCaptions = getIntent().getBooleanExtra("captions", false);
        position = live ? 0 : getIntent().getLongExtra("position", 0);
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (stream == null || isFinishing() || waiting) return;
        openPlayer();
    }

    private void openPlayer() {
        if (failed) {
            showError();
            return;
        }
        // Media3's default exception logging can include signed media URLs.
        Log.setLogLevel(Log.LOG_LEVEL_OFF);
        if (httpClient == null) {
            httpClient = (OkHttpClient) getLastNonConfigurationInstance();
            if (httpClient == null) {
                if (live && getIntent().getBooleanExtra("requiresFreshStreamUrl", false)) {
                    temporaryEntry = new NativePlaybackRequest.TemporaryEntry(stream, !hls);
                }
                httpClient = NativePlaybackRequest.client(stream,
                    getIntent().getBundleExtra("headers"), temporaryEntry);
            }
        }
        OkHttpDataSource.Factory dataSource = new OkHttpDataSource.Factory(httpClient);
        DefaultMediaSourceFactory mediaSources = new DefaultMediaSourceFactory(dataSource);
        NativePlaybackRequest.TemporaryEntry entry = temporaryEntry;
        if (entry != null) {
            mediaSources.setLoadErrorHandlingPolicy(new DefaultLoadErrorHandlingPolicy() {
                @Override
                public long getRetryDelayMsFor(LoadErrorInfo error) {
                    long retryDelay = super.getRetryDelayMsFor(error);
                    if (entry.reopenRejected()
                        || (retryDelay != C.TIME_UNSET && entry.wouldReopen(error.loadEventInfo.dataSpec.uri))) {
                        // Retrying this request would reopen the same portal lease.
                        retryNeedsFreshLink = true;
                        return C.TIME_UNSET;
                    }
                    return retryDelay;
                }
            });
        }
        DefaultRenderersFactory renderers = new DefaultRenderersFactory(this)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON);
        player = new ExoPlayer.Builder(this, renderers)
            // Channels start sooner than with the defaults; a stall still waits for a real buffer.
            .setLoadControl(new androidx.media3.exoplayer.DefaultLoadControl.Builder()
                .setBufferDurationsMs(15_000, 50_000, 1_000, 2_500).build())
            .setMediaSourceFactory(mediaSources)
            .setSeekBackIncrementMs(15_000)
            .setSeekForwardIncrementMs(30_000)
            .setAudioAttributes(AudioAttributes.DEFAULT, true)
            .setHandleAudioBecomingNoisy(true)
            .setUsePlatformDiagnostics(false)
            .build();
        player.setVolume(nativeVolume);
        if (trackPreferences == null) {
            // The app seeds captions. Android's caption language must not turn them on by itself.
            trackPreferences = player.getTrackSelectionParameters().buildUpon()
                .setPreferredTextLanguages()
                .setIgnoredTextSelectionFlags(~C.SELECTION_FLAG_FORCED).build();
        }
        player.setTrackSelectionParameters(trackPreferences);
        stats = new PlaybackStatsListener(false, null);
        player.addAnalyticsListener(stats);
        player.addListener(new Player.Listener() {
            @Override
            public void onIsPlayingChanged(boolean isPlaying) {
                started |= isPlaying;
                outputSince = isPlaying ? android.os.SystemClock.elapsedRealtime() : 0;
                checkpointHandler.removeCallbacks(watchOutput);
                if (isPlaying) checkpointHandler.postDelayed(watchOutput, 250);
                playingSince = isPlaying ? android.os.SystemClock.elapsedRealtime() : 0;
                if (isPlaying) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                if (isPlaying) panel.busy(0);
            }

            @Override
            public void onRenderedFirstFrame() {
                firstFrame = true;
                panel.quality(player == null ? 0 : player.getVideoSize().height);
            }

            @Override
            public void onTracksChanged(Tracks tracks) {
                controls.updateTracks(tracks);
                if (hasUnsupportedTrack(tracks, C.TRACK_TYPE_VIDEO)
                    || hasUnsupportedTrack(tracks, C.TRACK_TYPE_AUDIO)) {
                    cannotDecode();
                    return;
                }
                selectInitialCaption(tracks);
            }

            @Override
            public void onPlayWhenReadyChanged(boolean playWhenReady, int reason) {
                panel.playing(playWhenReady);
                panel.pin(!playWhenReady && started);
            }

            @Override
            public void onPlaybackStateChanged(int state) {
                if (failed) return;
                stalledSince = state == Player.STATE_BUFFERING ? android.os.SystemClock.elapsedRealtime() : 0;
                if (state == Player.STATE_BUFFERING && started) panel.busy(R.string.player_reconnecting);
                if (state == Player.STATE_READY) panel.busy(0);
                if (state == Player.STATE_READY) {
                    if (lacksSoundOrPicture()) {
                        cannotDecode();
                        return;
                    }
                    applyInitialSeek();
                    canSnapshotCurrentPlayer = !preserveSavedPosition;
                    positionVerified |= canSnapshotCurrentPlayer;
                }
                if (state == Player.STATE_ENDED && player.getPlaybackState() == Player.STATE_ENDED
                    && !isFinishing()) {
                    // A live server that closes the connection has not ended the channel.
                    if (reconnectLive()) return;
                    // A single-use portal link cannot be reopened here: the page asks for a new one.
                    if (live && started && temporaryEntry != null) failed = true;
                    ended = true;
                    finish();
                }
            }

            @Override
            public void onPlayerError(PlaybackException error) {
                if (!hls && !isFinishing() && error.getCause() instanceof UnrecognizedInputFormatException) {
                    // A manifest may be served behind an extensionless URL or a redirect.
                    HttpUrl manifest = entry == null ? stream : entry.prepareHlsManifest();
                    if (manifest != null) {
                        hls = true;
                        prepareStream(manifest);
                        return;
                    }
                    retryNeedsFreshLink = true;
                }
                if ((isDecodingError(error) || (!started && isUnknownFormat(error))) && canHandOver()) {
                    cannotDecode();
                    return;
                }
                NaviLog.add("ExoPlayer: " + error.getErrorCodeName());
                if (reconnectLive()) return;
                failed = true;
                if (retryNeedsFreshLink) {
                    finish();
                    return;
                }
                leaveOrShowError();
            }
        });
        view.setPlayer(live ? new ForwardingPlayer(player) {
            @Override
            public Player.Commands getAvailableCommands() {
                return super.getAvailableCommands().buildUpon().removeAll(
                    Player.COMMAND_SEEK_TO_DEFAULT_POSITION, Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
                    Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM, Player.COMMAND_SEEK_TO_PREVIOUS,
                    Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, Player.COMMAND_SEEK_TO_NEXT,
                    Player.COMMAND_SEEK_TO_MEDIA_ITEM, Player.COMMAND_SEEK_BACK, Player.COMMAND_SEEK_FORWARD
                ).build();
            }

            @Override
            public boolean isCommandAvailable(int command) {
                return getAvailableCommands().contains(command);
            }
        } : player);
        startSince = android.os.SystemClock.elapsedRealtime();
        prepareStream(stream);
        checkpointHandler.removeCallbacks(watchProgress);
        checkpointHandler.postDelayed(watchProgress, 1000);
    }

    /** A stream that neither starts nor fails, or whose picture stands still, must not leave the viewer waiting. */
    private final Runnable watchProgress = new Runnable() {
        @Override
        public void run() {
            if (player == null || failed || waiting || isFinishing()) return;
            checkpointHandler.postDelayed(this, 1000);
            if (!player.getPlayWhenReady()) {
                startSince = android.os.SystemClock.elapsedRealtime();
                frozenSince = 0;
                stalledSince = player.getPlaybackState() == Player.STATE_BUFFERING ? startSince : 0;
                return;
            }
            long now = android.os.SystemClock.elapsedRealtime();
            if (!started) {
                if (now - startSince > (canHandOver() ? 8_000 : 25_000)) giveUp("no start");
                return;
            }
            if (stalledSince > 0 && now - stalledSince > 12_000) {
                stalledSince = now;
                if (!reconnectLive()) giveUp("stalled");
                return;
            }
            // The sound goes on and the picture does not: the box's decoder gave up without a word.
            int frames = rendered(player.getVideoDecoderCounters());
            boolean moving = !player.isPlaying() || frames != lastFrames
                || !player.getCurrentTracks().isTypeSelected(C.TRACK_TYPE_VIDEO);
            lastFrames = frames;
            if (moving) frozenSince = 0;
            else if (frozenSince == 0) frozenSince = now;
            else if (now - frozenSince > 5_000 && canHandOver()) cannotDecode();
        }
    };

    private void giveUp(String why) {
        android.util.Log.i("NaviPlayer", why);
        NaviLog.add("ExoPlayer: " + why);
        if (canHandOver()) EngineMemory.remember(this, EngineMemory.key(getIntent()));
        failed = true;
        player.stop();
        leaveOrShowError();
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumePlayer();
    }

    private void resumePlayer() {
        if (player != null && !failed && !isFinishing()) {
            openMediaSession();
            player.setPlayWhenReady(autoplay);
        }
        checkpointHandler.removeCallbacks(cacheCheckpoint);
        checkpointHandler.post(cacheCheckpoint);
    }

    private void openMediaSession() {
        Player sessionPlayer = new ForwardingSimpleBasePlayer(player) {
            @Override
            protected State getState() {
                State state = super.getState();
                // Media3 errors can carry provider URLs, which the system session does not need.
                return state.buildUpon().setPlayerError(null).build();
            }

            @Override
            protected ListenableFuture<?> handleStop() {
                finish();
                return Futures.immediateVoidFuture();
            }
        };
        mediaSession = new MediaSession.Builder(this, sessionPlayer)
            .setId(UUID.randomUUID().toString())
            .setCallback(new MediaSession.Callback() {
                @Override
                public ListenableFuture<MediaSession.ConnectionResult> onConnectAsync(
                    MediaSession session, MediaSession.ControllerInfo controller) {
                    if (!controller.isTrusted()) {
                        return Futures.immediateFuture(MediaSession.ConnectionResult.reject());
                    }
                    // Keep provider URLs and media-item replacement out of Android's transport controls.
                    Player.Commands.Builder commands = new Player.Commands.Builder()
                        .addAll(Player.COMMAND_PLAY_PAUSE, Player.COMMAND_STOP);
                    if (!live) commands.addAll(Player.COMMAND_SEEK_BACK, Player.COMMAND_SEEK_FORWARD);
                    return Futures.immediateFuture(MediaSession.ConnectionResult.accept(SessionCommands.EMPTY, commands.build()));
                }

                @Override
                public boolean onMediaButtonEvent(MediaSession session, MediaSession.ControllerInfo controller, Intent intent) {
                    KeyEvent event = intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
                    return controller.isTrusted() && event != null
                        && event.getKeyCode() == KeyEvent.KEYCODE_MEDIA_STOP && handleExitKey(event);
                }
            }).build();
    }

    @Override
    public Object onRetainNonConfigurationInstance() {
        return httpClient;
    }

    private void prepareStream(HttpUrl url) {
        canSnapshotCurrentPlayer = false;
        preserveSavedPosition = false;
        MediaItem.Builder media = new MediaItem.Builder().setUri(url.toString());
        if (hls) media.setMimeType(MimeTypes.APPLICATION_M3U8);
        else if (getIntent().getBooleanExtra("dash", false)) media.setMimeType(MimeTypes.APPLICATION_MPD);
        initialSeek = live ? 0 : position;
        player.setMediaItem(media.build());
        player.prepare();
    }

    private void applyInitialSeek() {
        long seek = initialSeek;
        initialSeek = 0;
        if (seek <= 0) return;
        // An out-of-range seek during preparation can leave a progressive stream at EOF.
        long length = player.getDuration();
        if (length != C.TIME_UNSET && seek >= length) return;
        preserveSavedPosition = !player.isCurrentMediaItemSeekable();
        if (!preserveSavedPosition) player.seekTo(seek);
    }

    private void selectInitialCaption(Tracks tracks) {
        if (!seedCaptions) return;
        for (Tracks.Group group : tracks.getGroups()) {
            if (group.getType() != C.TRACK_TYPE_TEXT) continue;
            for (int index = 0; index < group.length; index++) {
                if (!group.isTrackSupported(index)
                    || (group.getTrackFormat(index).selectionFlags & C.SELECTION_FLAG_FORCED) != 0) continue;
                seedCaptions = false;
                player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
                    .setOverrideForType(new TrackSelectionOverride(group.getMediaTrackGroup(), index)).build());
                return;
            }
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
            controller.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            controller.hide(WindowInsetsCompat.Type.systemBars());
        }
    }

    private static boolean hasUnsupportedTrack(Tracks tracks, int type) {
        return tracks.containsType(type) && !tracks.isTypeSupported(type, true);
    }

    private final PlayerPanel.Host panelHost = new PlayerPanel.Host() {
        @Override
        public void togglePlay() {
            if (player != null) player.setPlayWhenReady(!player.getPlayWhenReady());
        }

        @Override
        public void seekBy(int seconds) {
            if (player == null || live) return;
            seekTo(player.getCurrentPosition() + seconds * 1000L);
            panel.show(false);
        }

        @Override
        public void seekTo(long to) {
            if (player == null || live) return;
            long length = player.getDuration();
            player.seekTo(Math.max(0, length > 0 ? Math.min(to, length - 1000) : to));
        }

        @Override
        public long positionMs() {
            return player == null ? 0 : player.getCurrentPosition();
        }

        @Override
        public long durationMs() {
            return player == null ? 0 : Math.max(0, player.getDuration());
        }

        @Override
        public void changeChannel(String direction) {
            NativePlayerActivity.this.changeChannel(direction);
        }

        @Override
        public void chooseAudio(android.view.View anchor) {
            controls.showAudio(anchor);
        }

        @Override
        public void chooseSubtitles(android.view.View anchor) {
            controls.showSubtitles(anchor);
        }

        @Override
        public Runnable quality(android.view.View anchor) {
            return () -> controls.showQuality(anchor);
        }

        @Override
        public Runnable picture(android.view.View anchor) {
            return () -> controls.showPicture(anchor);
        }

        @Override
        public Runnable engine() {
            return getCallingActivity() == null ? null : NativePlayerActivity.this::switchEngine;
        }

        @Override
        public void toggleMute() {
            if (player == null) return;
            nativeVolume = nativeVolume == 0f ? audibleVolume : 0f;
            player.setVolume(nativeVolume);
            panel.muted(nativeVolume == 0f);
        }

        @Override
        public void openArchive() {
            MainActivity.openArchiveNext();
            finish();
        }

        @Override
        public void leave() {
            finish();
        }
    };

    /** A channel that was playing and dropped: open it again a few times before giving up. */
    private boolean reconnectLive() {
        if (!live || !started || retryNeedsFreshLink || temporaryEntry != null || isFinishing()) return false;
        if (playingSince > 0 && android.os.SystemClock.elapsedRealtime() - playingSince > 30_000) liveRetries = 0;
        if (liveRetries >= 5) return false;
        liveRetries++;
        checkpointHandler.postDelayed(() -> {
            if (player != null && !isFinishing() && !failed) prepareStream(stream);
        }, 700L * liveRetries);
        return true;
    }

    /** The page opens the stream in the second engine when this one cannot. */
    private void leaveOrShowError() {
        if (!canHandOver()) {
            showError();
            return;
        }
        if (!hold()) finish();
    }

    private boolean canHandOver() {
        return getIntent().getBooleanExtra("fallback", false) && !isFinishing() && !waiting;
    }

    private static boolean isUnknownFormat(PlaybackException error) {
        return error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED
            || error.errorCode == PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED;
    }

    private static boolean isDecodingError(PlaybackException error) {
        int code = error.errorCode;
        return (code >= PlaybackException.ERROR_CODE_DECODER_INIT_FAILED && code < 5000)
            || code == PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED
            || code == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED
            || code == PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED;
    }

    /** The sound or the picture has a format this engine cannot play: MPV takes over, now and next time. */
    private void cannotDecode() {
        if (failed || isFinishing() || waiting) return;
        failed = true;
        checkpointHandler.removeCallbacks(watchOutput);
        if (!canHandOver()) {
            player.stop();
            showError();
            return;
        }
        android.util.Log.i("NaviPlayer", "no sound or picture in this engine, handing over");
        NaviLog.add("ExoPlayer: no sound or picture, MPV takes over");
        EngineMemory.remember(this, EngineMemory.key(getIntent()));
        if (!live || !hold()) finish();
    }

    /**
     * Some formats are not reported at all: the stream plays with no sound track, or a decoder stays
     * silent. Look at what really comes out during the first seconds.
     */
    private void checkOutput() {
        if (player == null || failed || waiting || isFinishing() || outputSince == 0) return;
        long playing = android.os.SystemClock.elapsedRealtime() - outputSince;
        if (playing > 4000 || !canHandOver()) return;
        Tracks tracks = player.getCurrentTracks();
        boolean silent = playing >= 1500 && tracks.isTypeSelected(C.TRACK_TYPE_AUDIO)
            && rendered(player.getAudioDecoderCounters()) == 0;
        boolean black = playing >= 2500 && tracks.isTypeSelected(C.TRACK_TYPE_VIDEO) && !firstFrame;
        if (silent || black) cannotDecode();
        else checkpointHandler.postDelayed(watchOutput, 250);
    }

    /** A format the container reader does not know is left out of the list: only sound or only picture remains. */
    private boolean lacksSoundOrPicture() {
        if (!canHandOver()) return false;
        Tracks tracks = player.getCurrentTracks();
        return !tracks.isEmpty()
            && tracks.containsType(C.TRACK_TYPE_VIDEO) != tracks.containsType(C.TRACK_TYPE_AUDIO);
    }

    private static int rendered(androidx.media3.exoplayer.DecoderCounters counters) {
        if (counters == null) return 0;
        counters.ensureUpdated();
        return counters.renderedOutputBufferCount + counters.skippedOutputBufferCount + counters.droppedBufferCount;
    }

    /** The viewer wants the same stream in the other player. */
    private void switchEngine() {
        if (isFinishing() || waiting) return;
        switchEngine = true;
        if (live && hold()) return;
        finish();
        overridePendingTransition(0, 0);
    }

    /** Channel up or down: the page knows the list, so it opens the next channel, in this same screen. */
    private void changeChannel(String direction) {
        if (!live || isFinishing()) return;
        if (waiting) {
            MainActivity.changeHeldChannel(this, direction);
            return;
        }
        zap = direction;
        if (hold()) return;
        finish();
        overridePendingTransition(0, 0);
    }

    private boolean hold() {
        if (getCallingActivity() == null || waiting) return false;
        Intent result = playbackResult();
        if (!MainActivity.hold(this, requestId, result)) return false;
        waiting = true;
        takeCheckpoint(requestId);
        checkpointHandler.removeCallbacksAndMessages(null);
        checkpointHandler.postDelayed(giveUpWaiting, 12_000);
        controls.dismiss();
        releaseMediaSession();
        releasePlayer();
        panel.pin(false);
        panel.busy(failed || switchEngine ? R.string.player_second : R.string.player_starting);
        return true;
    }

    @Override
    public boolean show(Intent next) {
        if (!waiting || isFinishing() || next.getComponent() == null
            || !NativePlayerActivity.class.getName().equals(next.getComponent().getClassName())) return false;
        waiting = false;
        checkpointHandler.removeCallbacksAndMessages(null);
        setIntent(next);
        readStream();
        httpClient = null;
        temporaryEntry = null;
        retryNeedsFreshLink = false;
        failed = false;
        switchEngine = false;
        zap = null;
        liveRetries = 0;
        playingSince = 0;
        outputSince = 0;
        firstFrame = false;
        ended = false;
        started = false;
        autoplay = true;
        positionVerified = false;
        canSnapshotCurrentPlayer = false;
        preserveSavedPosition = false;
        duration = 0;
        played = 0;
        trackPreferences = null;
        readRequest();
        frozenSince = 0;
        stalledSince = 0;
        lastFrames = 0;
        panel.muted(nativeVolume == 0f);
        panel.open(getIntent().getStringExtra("title"), live, getString(R.string.engine_exo_short));
        openPlayer();
        resumePlayer();
        return true;
    }

    @Override
    public void dismissHeld() {
        if (!waiting) return;
        waiting = false;
        checkpointHandler.removeCallbacksAndMessages(null);
        if (!isFinishing()) finish();
        overridePendingTransition(0, 0);
    }

    private void showError() {
        view.setCustomErrorMessage(getString(R.string.native_playback_failed));
        panel.busy(0);
        panel.show(true);
        releaseMediaSession();
    }

    private void releaseMediaSession() {
        if (mediaSession == null) return;
        mediaSession.release();
        mediaSession = null;
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        // Home can be followed by a launcher relaunch before onStop delivers the result.
        if (!isFinishing()) finish();
    }

    @Override
    protected void onPause() {
        checkpointHandler.removeCallbacks(cacheCheckpoint);
        releaseMediaSession();
        if (player != null) {
            autoplay = player.getPlayWhenReady();
            player.pause();
            if (!isFinishing() && ownsCheckpoint()) pausedCheckpoint = playbackResult();
        }
        super.onPause();
    }

    private void releasePlayer() {
        checkpointHandler.removeCallbacks(watchOutput);
        if (player != null) {
            snapshot();
            played = playedMs();
            trackPreferences = player.getTrackSelectionParameters();
            view.setPlayer(null);
            player.release();
            player = null;
        }
        if (temporaryEntry != null && httpClient != null) httpClient.connectionPool().evictAll();
    }

    @Override
    protected void onStop() {
        if (controls != null) controls.dismiss();
        releasePlayer();
        super.onStop();
        // Other ways of leaving the player may stop it without a user leave hint.
        if (!isFinishing() && !isChangingConfigurations()) finish();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        snapshot();
        if (view != null) outState.putInt("pictureMode", view.getPictureMode());
        outState.putFloat("volume", nativeVolume);
        outState.putLong("position", position);
        outState.putLong("duration", duration);
        outState.putBoolean("positionVerified", positionVerified);
        outState.putBoolean("started", started);
        outState.putLong("played", playedMs());
        outState.putBoolean("failed", failed);
        outState.putBoolean("hls", hls);
        outState.putBoolean("playWhenReady", autoplay);
        outState.putBoolean("seedCaptions", seedCaptions);
        TrackSelectionParameters tracks = player == null ? trackPreferences : player.getTrackSelectionParameters();
        if (tracks != null) outState.putBundle("trackPreferences", tracks.toBundle());
        super.onSaveInstanceState(outState);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (waiting) {
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                int code = event.getKeyCode();
                if (code == KeyEvent.KEYCODE_CHANNEL_UP || code == KeyEvent.KEYCODE_DPAD_UP) changeChannel("up");
                else if (code == KeyEvent.KEYCODE_CHANNEL_DOWN || code == KeyEvent.KEYCODE_DPAD_DOWN) changeChannel("down");
            }
            return handleExitKey(event) || isMoveKey(event.getKeyCode()) || super.dispatchKeyEvent(event);
        }
        if (live && event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
            int code = event.getKeyCode();
            boolean picture = view != null && !panel.isUp() && !controls.isDialogOpen();
            if (code == KeyEvent.KEYCODE_CHANNEL_UP || code == KeyEvent.KEYCODE_MEDIA_PREVIOUS
                || (picture && code == KeyEvent.KEYCODE_DPAD_UP)) {
                changeChannel("up");
                return true;
            }
            if (code == KeyEvent.KEYCODE_CHANNEL_DOWN || code == KeyEvent.KEYCODE_MEDIA_NEXT
                || (picture && code == KeyEvent.KEYCODE_DPAD_DOWN)) {
                changeChannel("down");
                return true;
            }
        }
        if (handleExitKey(event)) return true;
        if (panel == null || controls.isDialogOpen()) return super.dispatchKeyEvent(event);
        int key = event.getKeyCode();
        boolean press = event.getAction() == KeyEvent.ACTION_DOWN;
        if (key == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || key == KeyEvent.KEYCODE_MEDIA_PLAY || key == KeyEvent.KEYCODE_MEDIA_PAUSE) {
            if (press && event.getRepeatCount() == 0 && player != null) {
                player.setPlayWhenReady(key == KeyEvent.KEYCODE_MEDIA_PLAY || (key != KeyEvent.KEYCODE_MEDIA_PAUSE && !player.getPlayWhenReady()));
                panel.show(false);
            }
            return true;
        }
        if (!live && (key == KeyEvent.KEYCODE_MEDIA_REWIND || (!panel.isUp() && key == KeyEvent.KEYCODE_DPAD_LEFT))) {
            if (press) panelHost.seekBy(-10);
            return true;
        }
        if (!live && (key == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD || (!panel.isUp() && key == KeyEvent.KEYCODE_DPAD_RIGHT))) {
            if (press) panelHost.seekBy(10);
            return true;
        }
        if (!panel.isUp()) {
            if (!isMoveKey(key) && key != KeyEvent.KEYCODE_ENTER && key != KeyEvent.KEYCODE_MENU && key != KeyEvent.KEYCODE_INFO)
                return super.dispatchKeyEvent(event);
            if (press && event.getRepeatCount() == 0) panel.show(true);
            return true;
        }
        if (press) panel.keep();
        if (press && (isMoveKey(key) || key == KeyEvent.KEYCODE_ENTER) && !panel.hasRemote()) return true;
        return super.dispatchKeyEvent(event);
    }

    private static boolean isMoveKey(int code) {
        return (code >= KeyEvent.KEYCODE_DPAD_UP && code <= KeyEvent.KEYCODE_DPAD_CENTER)
            || code == KeyEvent.KEYCODE_CHANNEL_UP || code == KeyEvent.KEYCODE_CHANNEL_DOWN;
    }

    private boolean handleExitKey(KeyEvent event) {
        int code = event.getKeyCode();
        if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_MEDIA_STOP) {
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) finish();
            return true;
        }
        return false;
    }

    @Override
    public void finish() {
        if (waiting) {
            // Nothing plays here any more; the page already has the result of the last stream.
            waiting = false;
            checkpointHandler.removeCallbacksAndMessages(null);
            MainActivity.releaseHeld(this, !timedOut);
            setResult(RESULT_CANCELED, new Intent().putExtra("requestId", requestId));
            super.finish();
            return;
        }
        Intent result = playbackResult();
        if (ownsCheckpoint() && !isFinishing()) {
            pausedCheckpoint = result;
            Bundle content = getIntent().getBundleExtra("checkpointContent");
            if (content != null) {
                new NativePlaybackCheckpoints(this).saveResult(content, requestId, result);
            }
        }
        setResult(RESULT_OK, result);
        // Android can route media buttons to this session until onStop runs.
        releaseMediaSession();
        super.finish();
    }

    /** Run the child's final snapshot path before the framework marks it finishing. */
    static boolean finishRequest(String id) {
        NativePlayerActivity activity = current.get();
        if (activity == null || !id.equals(activity.requestId)) return false;
        if (!activity.isFinishing()) activity.finish();
        return true;
    }

    @Override
    protected void onDestroy() {
        if (current.get() == this) current.clear();
        if (panel != null) panel.close();
        super.onDestroy();
    }

    static Intent takeCheckpoint(String id) {
        if (!id.equals(checkpointId)) return null;
        Intent result = pausedCheckpoint;
        checkpointId = null;
        pausedCheckpoint = null;
        return result;
    }

    static void revokeCheckpoint(String id) {
        takeCheckpoint(id);
    }

    private boolean ownsCheckpoint() {
        return requestId != null && requestId.equals(checkpointId);
    }

    private Intent playbackResult() {
        snapshot();
        boolean completed = ended && started && !live;
        // At natural EOF, the terminal playhead gives the runtime of a stream
        // that did not advertise its duration. Back and Home keep the resume guard.
        if (completed && player != null) {
            duration = Math.max(1000, Math.max(player.getDuration(), player.getCurrentPosition()));
            position = duration;
        }
        boolean savePosition = positionVerified || completed;
        return new Intent().putExtra("requestId", requestId).putExtra("engine", "exo")
            .putExtra("savedAt", System.currentTimeMillis())
            .putExtra("position", savePosition ? position : 0)
            .putExtra("duration", savePosition ? duration : 0)
            .putExtra("played", playedMs()).putExtra("started", started)
            .putExtra("ended", completed || (live && ended)).putExtra("failed", failed)
            .putExtra("zap", zap).putExtra("switchEngine", switchEngine);
    }

    private long playedMs() {
        if (player == null) return played;
        if (stats == null) return played;
        PlaybackStats snapshot = stats.getCombinedPlaybackStats();
        return played + snapshot.getTotalPlayTimeMs();
    }

    private void snapshot() {
        if (player == null || live || !canSnapshotCurrentPlayer) return;
        duration = Math.max(0, player.getDuration());
        position = Math.max(0, player.getCurrentPosition());
        if (duration > 0) position = Math.min(duration, position);
    }
}
