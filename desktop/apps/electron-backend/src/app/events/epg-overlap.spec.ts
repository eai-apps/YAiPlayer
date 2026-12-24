import { dropStaleOverlaps } from './epg-overlap';

const row = (id: number, start: string, stop: string, sourceUrl = 'a') => ({
    id,
    start: `2026-12-22T${start}:00Z`,
    stop: `2026-12-22T${stop}:00Z`,
    sourceUrl,
});

describe('dropStaleOverlaps', () => {
    it('keeps the later stored of two overlapping programmes', () => {
        const rows = [row(1, '00:00', '02:30'), row(2, '00:55', '02:56')];
        expect(dropStaleOverlaps(rows).map((r) => r.id)).toEqual([2]);
    });

    it('prefers the more recently imported source', () => {
        const rows = [
            row(5, '00:00', '02:30', 'old'),
            row(1, '00:55', '02:56', 'new'),
        ];
        const updated = new Map([
            ['old', '2026-12-18'],
            ['new', '2026-12-22'],
        ]);
        expect(dropStaleOverlaps(rows, updated).map((r) => r.id)).toEqual([1]);
    });

    it('keeps neighbours that overlap by a few minutes', () => {
        const rows = [row(1, '00:00', '01:05'), row(2, '01:00', '02:00')];
        expect(dropStaleOverlaps(rows)).toHaveLength(2);
    });
});
