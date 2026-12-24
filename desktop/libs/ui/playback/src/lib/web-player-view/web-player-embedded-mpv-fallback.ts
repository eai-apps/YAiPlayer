import { signal, type Signal } from '@angular/core';
import {
    VideoPlayer,
    type ResolvedPortalPlayback,
} from '@iptvnator/shared/interfaces';
import type { PlaybackDiagnostic } from '@iptvnator/playback/util';

/** Support is asked once per app run; every web player view reads the answer. */
const supported = signal<boolean | null>(null);
let asked = false;

function askSupport(): void {
    if (asked || typeof window === 'undefined') return;
    const electron = window.electron;
    if (!electron?.getEmbeddedMpvSupport) return;
    asked = true;
    electron
        .getEmbeddedMpvSupport()
        .then((answer) => {
            if (answer?.inconclusive) {
                asked = false;
                return;
            }
            supported.set(!!answer?.supported);
        })
        .catch(() => {
            asked = false;
        });
}

/** True once Embedded MPV is known to work on this machine. */
export function embeddedMpvSupported(): boolean {
    askSupport();
    return supported() === true;
}

/**
 * Failures a different engine can fix: formats Chromium cannot decode, and
 * browser-only access limits. A dead source (network) or DRM stays with the
 * diagnostic panel.
 */
const MOVABLE = new Set<string>([
    'unsupported-container',
    'unsupported-codec',
    'media-decode-error',
    'unknown-playback-error',
    'browser-access-error',
]);

export interface WebPlayerEmbeddedMpvFallbackDeps {
    readonly player: Signal<VideoPlayer>;
    readonly playback: Signal<ResolvedPortalPlayback>;
    readonly sessionKey: Signal<string>;
    readonly enabled: () => boolean;
    readonly canMove: () => boolean;
    readonly move: (positionSeconds: number) => void;
    readonly position: () => number;
}

/**
 * YAiPlayer desktop: the built-in web players start fastest, so they stay
 * first; a stream they cannot decode continues in Embedded MPV in the same
 * window, without a click. A repeated failure right after the move is ignored
 * (no loop), a later visit of the same channel moves again.
 */
export const MPV_MOVE_AGAIN_AFTER_MS = 8_000;

export class WebPlayerEmbeddedMpvFallback {
    private readonly movedAt = new Map<string, number>();

    constructor(private readonly deps: WebPlayerEmbeddedMpvFallbackDeps) {
        askSupport();
    }

    tryMove(issue: PlaybackDiagnostic): boolean {
        const player = this.deps.player();
        if (
            player === VideoPlayer.EmbeddedMpv ||
            player === VideoPlayer.MPV ||
            player === VideoPlayer.VLC
        ) {
            return false;
        }
        if (!MOVABLE.has(String(issue.code))) return false;
        // The reason a stream did NOT move goes to the log: on a machine
        // where it never moves, this is the only trace of why.
        if (!this.deps.enabled() || supported() !== true) {
            console.warn(
                `[mpv-fallback] not moved (${issue.code}): ` +
                    (!this.deps.enabled()
                        ? 'fallback disabled in settings'
                        : `embedded MPV support = ${String(supported())}`)
            );
            return false;
        }
        const key = this.deps.sessionKey();
        const movedAt = this.movedAt.get(key);
        const justMoved =
            movedAt !== undefined &&
            Date.now() - movedAt < MPV_MOVE_AGAIN_AFTER_MS;
        if (justMoved || !this.deps.canMove()) {
            console.warn(
                `[mpv-fallback] not moved (${issue.code}): ` +
                    (justMoved
                        ? 'just moved'
                        : 'view cannot move right now')
            );
            return false;
        }
        this.movedAt.set(key, Date.now());
        console.warn(`[mpv-fallback] moving to embedded MPV (${issue.code})`);
        this.deps.move(this.deps.position());
        return true;
    }
}

/** Tests only. */
export function resetEmbeddedMpvFallbackSupport(value: boolean | null): void {
    supported.set(value);
    asked = value !== null;
}
