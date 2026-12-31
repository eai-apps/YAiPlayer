import { stopAtForeignRows } from './stalker-series-pagination';
import { groupStalkerCatalogRows } from './stalker-series-split';
import { resolveStalkerListedStreamUrl } from './stores/utils/stalker-link-semantics.utils';

describe('channels listed with a direct address', () => {
    it('keeps an address without an extension', () => {
        expect(
            resolveStalkerListedStreamUrl('http://192.0.2.10:80/a/b/3696')
        ).toBe('http://192.0.2.10:80/a/b/3696');
        expect(
            resolveStalkerListedStreamUrl(
                'ffmpeg http://stream.example.com:80/name/mpegts'
            )
        ).toBe('http://stream.example.com:80/name/mpegts');
    });

    it('does not take a portal channel reference for an address', () => {
        expect(
            resolveStalkerListedStreamUrl('ffmpeg http://localhost/ch/12_')
        ).toBeNull();
        expect(resolveStalkerListedStreamUrl('ch/12')).toBeNull();
    });
});

describe('a portal that ignores movie_id', () => {
    const film = { id: '1' };

    it('reads only the first page of foreign rows', () => {
        const response = { js: { data: [film], total_items: 9000 } };
        expect(stopAtForeignRows(response, 1, () => false)).toEqual({
            js: [film],
        });
        expect(stopAtForeignRows(response, 1, () => true)).toBe(response);
    });
});

describe('series titles', () => {
    it('drops the service tags of shows and keeps those of films', () => {
        const rows = [
            { id: '1', name: 'Show [02 из 08] [ua]', series: [1, 2] },
            { id: '2', name: 'Film [ua]' },
        ];
        expect(
            groupStalkerCatalogRows('vod', rows).map((row) => row.name)
        ).toEqual(['Show', 'Film [ua]']);
    });
});
