import {
    mapRegularSeriesEpisodes,
    mapRegularSeriesSeasons,
} from './stalker-series.adapters';
import {
    parseStalkerMediaEpisodeRef,
    splitStalkerEpisodeCode,
} from './stalker-media-episode';
import { resolveStalkerPlaybackLink } from './stores/utils/stalker-player-request.utils';

const row = (series: number[]) =>
    ({
        id: '25044',
        cmd: 'http://files/s02/S02E09.mkv',
        series,
        info: { name: 'Show [09 из 10]' },
    }) as never;

const episodes = (series: number[]) =>
    mapRegularSeriesEpisodes(
        mapRegularSeriesSeasons(row(series), []),
        undefined,
        'Show [09 из 10]',
        '25044',
        'embedded'
    );

describe('Stalker shows kept in one film row', () => {
    it('splits episode codes into seasons', () => {
        expect(splitStalkerEpisodeCode(1012104)).toEqual({
            season: 12,
            episode: 104,
        });
        expect(splitStalkerEpisodeCode(19)).toBeNull();
        const seasons = episodes([1001001, 1002001, 1002009]);
        expect(Object.keys(seasons)).toEqual(['1', '2']);
        expect(seasons['2'].map((e) => e.episode_num)).toEqual([1, 9]);
        const ref = parseStalkerMediaEpisodeRef(
            (seasons['2'][1] as never as { originalCmd: string }).originalCmd
        );
        expect(ref).toMatchObject({ movieId: '25044', code: 1002009 });
    });

    it('asks for the link by row id and code', async () => {
        const asked: Record<string, string>[] = [];
        const dataService = {
            sendIpcEvent: jest.fn(async (_type: string, body: never) => {
                asked.push((body as { params: Record<string, string> }).params);
                return { js: { cmd: 'ffmpeg http://files/S02E09.mkv?t=1' } };
            }),
        };
        const cmd = (
            episodes([1002009])['2'][0] as never as {
                originalCmd: string;
            }
        ).originalCmd;
        const result = await resolveStalkerPlaybackLink(
            {
                dataService: dataService as never,
                stalkerSession: {
                    ensureToken: async () => ({ token: 't' }),
                    getCachedToken: () => 't',
                    clearCachedToken: () => undefined,
                } as never,
            },
            {
                playlist: {
                    _id: 'p',
                    portalUrl: 'http://portal/c/',
                    macAddress: '00:1A:79:00:00:01',
                } as never,
                selectedContentType: 'vod',
                cmd,
                series: 9,
            }
        );
        expect(result.streamUrl).toContain('S02E09.mkv');
        expect(asked[0]).toMatchObject({
            cmd: '/media/25044.mpg',
            series: '1002009',
        });
    });
});
