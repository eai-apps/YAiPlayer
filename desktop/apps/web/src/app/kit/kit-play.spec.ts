import { toPlayback } from './kit-play';

describe('Kit playback', () => {
    it('keeps the channel live and lifts the player headers out', () => {
        expect(
            toPlayback({
                url: 'http://stream.example/1.ts',
                title: 'One',
                live: true,
                startTime: 30,
                headers: { 'user-agent': 'Box', cookie: 'a=1' },
            })
        ).toEqual({
            streamUrl: 'http://stream.example/1.ts',
            title: 'One',
            isLive: true,
            preferEmbeddedMpv: false,
            startTime: 0,
            headers: { cookie: 'a=1' },
            userAgent: 'Box',
        });
    });

    it('resumes a film', () => {
        const playback = toPlayback({
            url: 'http://stream.example/film.mkv',
            title: 'Film',
            live: false,
            startTime: 90,
        });
        expect(playback.startTime).toBe(90);
        expect(playback.preferEmbeddedMpv).toBe(true);
    });
});
