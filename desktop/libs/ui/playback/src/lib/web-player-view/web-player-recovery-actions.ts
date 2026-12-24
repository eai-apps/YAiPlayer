import { computed, linkedSignal, type Signal } from '@angular/core';
import type {
    InlinePlaybackPlayer,
    PlaybackDiagnostic,
    PlaybackRecommendationTarget,
} from '@iptvnator/playback/util';
import type {
    ResolvedPortalPlayback,
    VideoPlayer,
} from '@iptvnator/shared/interfaces';
import type { AndroidTvPlayback } from './android-tv-playback';
import type { FreshLivePlaybackResolver } from './android-native-playback-request';
import type {
    PlaybackBinding,
    PlaybackRecoverySession,
} from './playback-recovery-session';
import type { WebPlayerRecoveryController } from './web-player-recovery-controller';
import type { WebPlayerSourceSniff } from './web-player-source-sniff';
import { prepareWebPlaybackEngine } from './web-player-engine-preparation';
import { toVideoPlayer } from './web-player-recovery-policy';

export class WebPlayerRecoveryActions {
    private readonly renewedPlayback =
        linkedSignal<ResolvedPortalPlayback | null>(() => {
            this.options.formats.playback();
            this.options.sessionKey();
            return null;
        });
    readonly webPlayback = computed(
        () => this.renewedPlayback() ?? this.options.formats.playback()
    );
    readonly androidLinkStatus = computed(() => {
        const android = this.options.android();
        if (android.refreshingLink()) return 'LOADING';
        if (android.linkFailed()) return 'PORTALS.PLAYBACK_ERROR';
        return android.failed() || android.unavailable()
            ? 'TWO_STREAMS.PLAY_ERROR'
            : '';
    });

    constructor(
        private readonly options: {
            /** Live Auto and engine sniffing, as one pipeline. */
            formats: Pick<
                WebPlayerSourceSniff,
                'playback' | 'busy' | 'started'
            >;
            currentPlayback: () => ResolvedPortalPlayback;
            sessionKey: Signal<string>;
            surface: HTMLElement;
            android: () => AndroidTvPlayback;
            recovery: () => WebPlayerRecoveryController;
            session: PlaybackRecoverySession;
            requestedSavedEngine: Signal<VideoPlayer>;
            applySavedEngine: (player: VideoPlayer) => void;
            ownsBinding: (binding: PlaybackBinding) => boolean;
            reload: () => void;
            /** Desktop: portal resolver that mints a new live link (new token). */
            freshLive?: () => FreshLivePlaybackResolver | null | undefined;
        }
    ) {}

    private renewingLiveLink = false;

    /**
     * YAiPlayer desktop: a live portal stream whose token expired never
     * recovers on a plain reload, so Retry asks the portal for a new link.
     * Returns true while it owns the retry.
     */
    private renewLiveLinkOnDesktop(binding?: PlaybackBinding): boolean {
        const resolver = this.options.freshLive?.();
        const playback = this.options.currentPlayback();
        if (
            !resolver ||
            playback.isLive !== true ||
            playback.requiresFreshStreamUrl !== true ||
            !resolver.available()
        ) {
            return false;
        }
        if (this.renewingLiveLink) return true;
        this.renewingLiveLink = true;
        const key = this.options.sessionKey();
        const plainRetry = () => {
            if (key === this.options.sessionKey()) {
                if (binding) this.options.session.settle(binding);
                this.options.recovery().retryPlayback();
            }
        };
        resolver
            .resolve()
            .then((fresh) => {
                if (key !== this.options.sessionKey()) return;
                if (!fresh || !this.options.session.beginRetry()) {
                    plainRetry();
                    return;
                }
                console.warn('[retry] live link renewed from the portal');
                this.renewedPlayback.set(fresh);
                this.options.reload();
            })
            .catch((error) => {
                console.warn('[retry] could not renew the live link', error);
                plainRetry();
            })
            .finally(() => {
                this.renewingLiveLink = false;
            });
        return true;
    }

    readonly handlePlaybackIssue = (
        issue: PlaybackDiagnostic | null,
        binding: PlaybackBinding
    ): void => {
        if (!this.options.android().suspended())
            this.options.recovery().handlePlaybackIssue(issue, binding);
    };

    readonly handlePlaybackStarted = (binding: PlaybackBinding): void => {
        const { android, recovery, ownsBinding, formats } = this.options;
        if (android().suspended()) return;
        recovery().syncSession();
        if (ownsBinding(binding) && !formats.busy()) formats.started();
    };

    readonly requestRecommendedPlayer = (
        target: PlaybackRecommendationTarget
    ): void => {
        if (this.options.android().pending()) return;
        const switchPlayer = () =>
            this.options.recovery().requestRecommendedPlayer(target);
        if (
            target === 'mpv' ||
            target === 'vlc' ||
            !this.refreshWebLink(switchPlayer, target)
        )
            switchPlayer();
    };

    readonly returnToWeb = (): void => {
        if (!this.refreshWebLink()) this.options.android().returnToWeb();
    };

    readonly retryPlayback = (binding?: PlaybackBinding): void => {
        if (this.options.android().suspended()) {
            if (!binding) this.returnToWeb();
            return;
        }
        const recovery = this.options.recovery();
        recovery.syncSession();
        if (binding && !this.options.ownsBinding(binding)) return;
        if (this.refreshWebLink()) return;
        if (this.renewLiveLinkOnDesktop(binding)) return;
        // A current engine can remain buffering after an earlier manual retry.
        // Its wait notice is a fresh user action, not a duplicate old callback.
        if (binding) this.options.session.settle(binding);
        recovery.retryPlayback();
    };

    refreshWebLink(
        beforeReload?: () => void,
        target?: InlinePlaybackPlayer
    ): boolean {
        const { android, currentPlayback, surface, reload, applySavedEngine } =
            this.options;
        const player = android();
        if (!player.needsFreshLink(currentPlayback())) return false;
        const saved = this.options.requestedSavedEngine();
        const temporary =
            target ?? this.options.session.temporaryPlayerOverride();
        return player.refreshWeb(
            surface,
            () =>
                prepareWebPlaybackEngine(
                    temporary ? toVideoPlayer(temporary) : saved
                ),
            (playback) => {
                beforeReload?.();
                this.renewedPlayback.set(playback);
                applySavedEngine(saved);
                reload();
            }
        );
    }
}
