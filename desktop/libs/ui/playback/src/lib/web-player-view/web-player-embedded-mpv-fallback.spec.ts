import { signal } from '@angular/core';
import { VideoPlayer, type ResolvedPortalPlayback } from '@iptvnator/shared/interfaces';
import type { PlaybackDiagnostic } from '@iptvnator/playback/util';
import {
    WebPlayerEmbeddedMpvFallback,
    resetEmbeddedMpvFallbackSupport,
} from './web-player-embedded-mpv-fallback';

describe('YAiPlayer Embedded MPV fallback', () => {
    const issue = (code: string) => ({ code }) as unknown as PlaybackDiagnostic;
    let player: ReturnType<typeof signal<VideoPlayer>>;
    let key: ReturnType<typeof signal<string>>;
    let enabled: boolean;
    let movable: boolean;
    let move: jest.Mock;

    function create() {
        return new WebPlayerEmbeddedMpvFallback({
            player,
            playback: signal({ streamUrl: 'http://stream.example.test/1.m3u8' } as ResolvedPortalPlayback),
            sessionKey: key,
            enabled: () => enabled,
            canMove: () => movable,
            move,
            position: () => 42,
        });
    }

    beforeEach(() => {
        player = signal(VideoPlayer.VideoJs);
        key = signal('a');
        enabled = true;
        movable = true;
        move = jest.fn();
        resetEmbeddedMpvFallbackSupport(true);
    });

    afterAll(() => resetEmbeddedMpvFallbackSupport(null));

    it('moves a stream the web engine cannot decode, once per video', () => {
        const fallback = create();
        expect(fallback.tryMove(issue('media-decode-error'))).toBe(true);
        expect(move).toHaveBeenCalledWith(42);
        expect(fallback.tryMove(issue('media-decode-error'))).toBe(false);
        key.set('b');
        expect(fallback.tryMove(issue('unknown-playback-error'))).toBe(true);
    });

    it('moves the same channel again on a later visit', () => {
        const now = jest.spyOn(Date, 'now').mockReturnValue(1_000);
        const fallback = create();
        expect(fallback.tryMove(issue('media-decode-error'))).toBe(true);
        now.mockReturnValue(60_000);
        expect(fallback.tryMove(issue('media-decode-error'))).toBe(true);
        now.mockRestore();
    });

    it('leaves dead sources and DRM to the diagnostic panel', () => {
        const fallback = create();
        expect(fallback.tryMove(issue('network-error'))).toBe(false);
        expect(fallback.tryMove(issue('drm-or-encryption'))).toBe(false);
        expect(move).not.toHaveBeenCalled();
    });

    it('does nothing when switched off, unsupported, not movable or already on MPV', () => {
        enabled = false;
        expect(create().tryMove(issue('unsupported-codec'))).toBe(false);
        enabled = true;
        resetEmbeddedMpvFallbackSupport(false);
        expect(create().tryMove(issue('unsupported-codec'))).toBe(false);
        resetEmbeddedMpvFallbackSupport(true);
        movable = false;
        expect(create().tryMove(issue('unsupported-codec'))).toBe(false);
        movable = true;
        player.set(VideoPlayer.EmbeddedMpv);
        expect(create().tryMove(issue('unsupported-codec'))).toBe(false);
        expect(move).not.toHaveBeenCalled();
    });
});
