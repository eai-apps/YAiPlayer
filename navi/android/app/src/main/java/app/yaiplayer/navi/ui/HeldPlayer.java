package app.yaiplayer.navi.ui;

import android.content.Intent;

/**
 * A full-screen player that stays open while the page picks what plays next: the next channel,
 * or the same stream in the other engine. Nothing flashes between two channels.
 */
interface HeldPlayer {
    /** Plays the next stream in this same screen. False when it belongs to the other engine. */
    boolean show(Intent next);

    /** The next stream opened elsewhere. */
    void dismissHeld();
}
