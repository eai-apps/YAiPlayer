import { computed, effect, untracked, type Signal } from '@angular/core';
import type { ResolvedPortalPlayback } from '@iptvnator/shared/interfaces';
import type { AndroidTvPlayback } from './android-tv-playback';

/**
 * In the Android shell every stream starts in its full-screen player: a page
 * cannot read most provider streams (no CORS headers, MPEG-TS, MKV, AC-3) and a
 * single-use portal link must not be spent on trying. The page's own player is
 * for what the shell does not take, or when the viewer asks for it.
 */
export class AndroidNativeFirst {
    /** The shell's player owns this stream: no page engine is mounted for it. */
    readonly active = computed(() => {
        const { native, playback } = this.options;
        return (
            native.isShell &&
            !native.refused() &&
            (native.suspended() || native.canOpen(playback()))
        );
    });
    /** The full-screen player was closed: the page offers to open it again. */
    readonly idle = computed(
        () =>
            this.active() &&
            this.options.native.suspended() &&
            !this.options.native.pending()
    );

    constructor(
        private readonly options: {
            native: AndroidTvPlayback;
            playback: Signal<ResolvedPortalPlayback>;
            token: Signal<symbol>;
            live: Signal<boolean>;
            startTime: Signal<number>;
            captions: Signal<boolean>;
            surface: HTMLElement;
        }
    ) {
        effect(() => {
            this.options.token();
            if (!this.active() || this.options.native.suspended()) return;
            if (!this.options.playback().streamUrl.trim()) return;
            untracked(() => this.open());
        });
    }

    open(): void {
        const o = this.options;
        o.native.open(
            o.playback(),
            o.live(),
            o.startTime(),
            o.captions(),
            o.surface
        );
    }
}
