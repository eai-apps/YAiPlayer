import { directStalkerChannelUrl } from './stalker-player-request.utils';

describe('directStalkerChannelUrl', () => {
    it('keeps a whole channel address without an extension', () => {
        for (const url of [
            'http://192.0.2.10:80/name/mpegts',
            'http://tv.example.com:80/a/b/3696',
        ]) {
            expect(directStalkerChannelUrl(url)).toBe(url);
            expect(directStalkerChannelUrl(`ffmpeg ${url}`)).toBe(url);
        }
    });

    it('refuses placeholders and non-addresses', () => {
        expect(directStalkerChannelUrl('ffrt http://localhost/ch/5')).toBeNull();
        expect(directStalkerChannelUrl('http://tv.example.com/ch/5')).toBeNull();
        expect(directStalkerChannelUrl('/media/5.mpg')).toBeNull();
    });
});
