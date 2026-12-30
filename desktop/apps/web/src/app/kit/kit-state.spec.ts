import { Playlist } from '@iptvnator/shared/interfaces';
import { applyKitShare, KitTargets } from './kit-share';
import { readPendingFavorites } from './kit-pending';
import { buildKitState, KitSources } from './kit-state';

const playlist = (more: Partial<Playlist>) =>
    ({ _id: 'p', title: 'P', ...more }) as Playlist;

const sources = (more: Partial<KitSources> = {}): KitSources => ({
    favorites: async (meta) => meta.favorites ?? [],
    recents: async () => [],
    full: async () => null,
    xtreamFavorites: async () => [],
    xtreamRecents: async () => [],
    ...more,
});

const targets = () =>
    Object.fromEntries(
        [
            'm3uFavorite',
            'm3uRecent',
            'portalFavorite',
            'portalUnfavorite',
            'portalRecent',
            'forgetRecent',
            'catalogFavorite',
            'catalogRecent',
        ]
            .map((name) => [name, jest.fn(async () => null)])
            .concat([['contentId', jest.fn(async () => null)]])
    ) as unknown as jest.Mocked<KitTargets>;

describe('Kit state', () => {
    beforeEach(() => localStorage.clear());

    it('hands over only the starred channels of a large list', async () => {
        const items = Array.from({ length: 5000 }, (_, i) => ({
            url: `http://s.example/${i}`,
            name: `C${i}`,
        }));
        const state = await buildKitState(
            [
                playlist({
                    url: 'http://s.example/list.m3u',
                    favorites: ['http://s.example/7'],
                }),
            ],
            'ru',
            sources({
                full: async () =>
                    ({ playlist: { items } }) as unknown as Playlist,
            })
        );
        expect(state.rows[0].playlist.items.map((c) => c.name)).toEqual(['C7']);
        expect(state.rows[0].fromFile).toBe(false);
    });

    it('does not read the list of a source with nothing starred', async () => {
        const full = jest.fn(async () => null);
        await buildKitState([playlist({})], 'en', sources({ full }));
        expect(full).not.toHaveBeenCalled();
    });

    it('names Xtream favourites the way Kit keeps them', async () => {
        const state = await buildKitState(
            [
                playlist({
                    serverUrl: 'http://x.example',
                    username: 'u',
                    password: 'p',
                }),
            ],
            'en',
            sources({
                xtreamFavorites: async () => [
                    { xtream_id: 5, type: 'live', title: 'Five' },
                    { xtream_id: 6, type: 'series', title: 'Show' },
                ],
            })
        );
        expect(state.xtreamFavorites['p']).toEqual(['live:5']);
    });

    it('writes an M3U star where the classic theme reads it', async () => {
        const to = targets();
        await applyKitShare(
            to,
            playlist({ url: 'http://s.example/list.m3u' }),
            'favorites',
            [{ k: 0, id: 'a', n: 'A', direct: 'http://s.example/a' }],
            []
        );
        expect(to.m3uFavorite).toHaveBeenCalledWith(
            'p',
            true,
            'http://s.example/a'
        );
    });

    it('keeps an Xtream star until the catalog has the item', async () => {
        const source = playlist({
            serverUrl: 'http://x.example',
            username: 'u',
        });
        const item = { k: 0, id: '5', n: 'Five' };
        await applyKitShare(targets(), source, 'favorites', [item], []);
        expect(readPendingFavorites('p')).toHaveLength(1);
        await applyKitShare(targets(), source, 'favorites', [], [item]);
        expect(readPendingFavorites('p')).toHaveLength(0);
    });
});
