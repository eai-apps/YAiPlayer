import {
    groupStalkerSeasonRows,
    siblingSeasonsFromRows,
    stalkerSeasonFromTitle,
    stalkerSeriesBaseTitle,
} from './stalker-season-grouping';
import { pinStalkerEpisodeInUrl } from './stores/utils/stalker-player-request.utils';

describe('Stalker season rows (portal without a series section)', () => {
    it('reads the season and the base title', () => {
        expect(stalkerSeasonFromTitle('Синтетика [S02]')).toBe(2);
        expect(stalkerSeasonFromTitle('Синтетика 3 сезон')).toBe(3);
        expect(stalkerSeasonFromTitle('Синтетика')).toBeNull();
        expect(
            stalkerSeriesBaseTitle('Тест / Test [S01] [04 из 08] [ua] [ru]')
        ).toBe('Тест / Test');
    });

    it('groups the seasons of one show into one card', () => {
        const rows = [
            { id: '2', name: 'Шоу [S02]', cmd: '/media/2.mpg', series: [1, 2], category_id: '5' },
            { id: '9', name: 'Фильм', cmd: '/media/9.mpg', category_id: '5' },
            { id: '1', name: 'Шоу [S01]', cmd: '/media/1.mpg', series: [1, 2, 3], category_id: '5' },
        ];
        const grouped = groupStalkerSeasonRows(rows);
        expect(grouped.map((row) => row.name)).toEqual(['Шоу', 'Фильм']);
        expect(grouped[0].yai_seasons?.map((s) => s.seasonNumber)).toEqual([1, 2]);
        expect(grouped[0].yai_seasons?.[0]).toMatchObject({
            id: '1',
            cmd: '/media/1.mpg',
            series: [1, 2, 3],
        });
        // idempotent: grouping again absorbs nothing twice
        expect(groupStalkerSeasonRows(grouped)).toHaveLength(2);
    });

    it('finds sibling seasons in a title search', () => {
        const seasons = siblingSeasonsFromRows(
            [
                { id: '3', name: 'Шоу [S03]', cmd: '/media/3.mpg', series: [1] },
                { id: '4', name: 'Другое [S01]', cmd: '/media/4.mpg', series: [1] },
            ],
            'Шоу [S02]'
        );
        expect(seasons.map((s) => s.id)).toEqual(['3']);
    });

    it('pins the requested episode into a season file URL', () => {
        expect(
            pinStalkerEpisodeInUrl(
                'http://media.example.test/show/s02/S02E01.mkv?token=x',
                5
            )
        ).toBe('http://media.example.test/show/s02/S02E05.mkv?token=x');
        expect(
            pinStalkerEpisodeInUrl('http://media.example.test/a.mkv', 5)
        ).toBe('http://media.example.test/a.mkv');
    });
});

import { cleanStalkerTitle } from './stores/utils/stalker-content-mappers';

describe('Stalker channel titles', () => {
    it('drops HTML and BB markup around names', () => {
        expect(cleanStalkerTitle('<b>Канал</b> <span style=color:lime>HD</span>')).toBe('Канал HD');
        expect(cleanStalkerTitle('[b]Канал[/b] [br]')).toBe('Канал');
        expect(cleanStalkerTitle('Шоу [S01]')).toBe('Шоу [S01]');
        expect(cleanStalkerTitle('&#1050;&#1072;')).toBe('Ка');
    });
});
