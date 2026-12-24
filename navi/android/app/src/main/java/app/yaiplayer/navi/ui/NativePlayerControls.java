package app.yaiplayer.navi.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.view.View;

import androidx.annotation.OptIn;
import androidx.media3.common.C;
import androidx.media3.common.Player;
import androidx.media3.common.Tracks;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.ui.PlayerView;
import androidx.media3.ui.TrackSelectionDialogBuilder;

import app.yaiplayer.navi.R;

/** The menus of the player: sound, subtitles, quality and the shape of the picture. */
@OptIn(markerClass = UnstableApi.class)
final class NativePlayerControls {
    private final Activity activity;
    private final NativePlayerView playerView;
    private final PlayerPanel panel;
    private Dialog dialog;

    NativePlayerControls(Activity activity, NativePlayerView playerView, PlayerPanel panel) {
        this.activity = activity;
        this.playerView = playerView;
        this.panel = panel;
    }

    boolean isDialogOpen() {
        return dialog != null;
    }

    void updateTracks(Tracks tracks) {
        panel.tracks(supportedTracks(tracks, C.TRACK_TYPE_AUDIO) > 0, supportedTracks(tracks, C.TRACK_TYPE_TEXT) > 0,
            supportedTracks(tracks, C.TRACK_TYPE_VIDEO) > 1);
    }

    void showAudio(View anchor) {
        showTracks(C.TRACK_TYPE_AUDIO, R.string.native_playback_audio, anchor);
    }

    void showSubtitles(View anchor) {
        showTracks(C.TRACK_TYPE_TEXT, R.string.native_playback_subtitles, anchor);
    }

    void showQuality(View anchor) {
        showTracks(C.TRACK_TYPE_VIDEO, R.string.native_playback_quality, anchor);
    }

    private static int supportedTracks(Tracks tracks, int type) {
        int count = 0;
        for (Tracks.Group group : tracks.getGroups()) {
            if (group.getType() != type) continue;
            for (int index = 0; index < group.length; index++) {
                if (group.isTrackSupported(index)) count++;
            }
        }
        return count;
    }

    private void showTracks(int type, int title, View anchor) {
        Player player = playerView.getPlayer();
        if (player == null) return;
        show(new TrackSelectionDialogBuilder(activity, activity.getString(title), player, type)
            .setIsDisabled(player.getTrackSelectionParameters().disabledTrackTypes.contains(type))
            .setShowDisableOption(type == C.TRACK_TYPE_TEXT).build(), anchor);
    }

    void showPicture(View anchor) {
        show(new AlertDialog.Builder(activity).setTitle(R.string.native_playback_picture)
            .setSingleChoiceItems(R.array.native_picture_modes, playerView.getPictureMode(), (dialog, mode) -> {
                playerView.setPictureMode(mode);
                dialog.dismiss();
            }).setNegativeButton(android.R.string.cancel, null).create(), anchor);
    }

    private void show(Dialog next, View anchor) {
        if (dialog != null) return;
        dialog = next;
        panel.pin(true);
        next.setOnDismissListener(closed -> {
            dialog = null;
            if (activity.isFinishing()) return;
            panel.pin(false);
            anchor.requestFocus();
        });
        next.show();
    }

    void dismiss() {
        if (dialog != null) dialog.dismiss();
    }
}
