package app.yaiplayer.navi.ui;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;

import androidx.annotation.OptIn;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.ui.AspectRatioFrameLayout;
import androidx.media3.ui.PlayerView;

import app.yaiplayer.navi.R;

/** Keeps the chosen picture shape when Media3 changes video size or quality. */
@OptIn(markerClass = UnstableApi.class)
public final class NativePlayerView extends PlayerView {
    private int pictureMode;
    private float sourceAspectRatio;

    public NativePlayerView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected void onFinishInflate() {
        super.onFinishInflate();
        styleTransport(this);
    }

    /** Remote and touch share one glass frame on every transport control. */
    private void styleTransport(View view) {
        if (view instanceof ImageButton) {
            view.setBackgroundResource(R.drawable.navi_glass_icon);
            view.setFocusable(true);
            view.setClickable(true);
            view.setDefaultFocusHighlightEnabled(false);
            int min = Math.round(48 * getResources().getDisplayMetrics().density);
            view.setMinimumWidth(min);
            view.setMinimumHeight(min);
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) styleTransport(group.getChildAt(i));
        }
    }

    public int getPictureMode() {
        return pictureMode;
    }

    public void setPictureMode(int mode) {
        pictureMode = mode >= 0 && mode < 5 ? mode : 0;
        int resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT;
        if (pictureMode == 1) resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM;
        if (pictureMode == 2) resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FILL;
        setResizeMode(resizeMode);
        onContentAspectRatioChanged(findViewById(androidx.media3.ui.R.id.exo_content_frame), sourceAspectRatio);
    }

    @Override
    protected void onContentAspectRatioChanged(AspectRatioFrameLayout frame, float aspectRatio) {
        sourceAspectRatio = aspectRatio;
        if (pictureMode == 3) aspectRatio = 16f / 9f;
        if (pictureMode == 4) aspectRatio = 4f / 3f;
        super.onContentAspectRatioChanged(frame, aspectRatio);
    }
}
