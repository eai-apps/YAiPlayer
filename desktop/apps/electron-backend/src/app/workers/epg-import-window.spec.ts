import { createEpgImportWindowFilter } from './epg-import-window';

describe('createEpgImportWindowFilter', () => {
    const now = Date.parse('2030-01-10T12:00:00Z');
    const at = (iso: string) => ({ start: iso, stop: iso });

    it('keeps everything when no setting is handed over', () => {
        const keep = createEpgImportWindowFilter(undefined, now);
        expect(keep([at('2031-01-01T00:00:00Z')])).toHaveLength(1);
    });

    it('keeps 3 days ahead by default and drops later programmes', () => {
        const keep = createEpgImportWindowFilter(3, now);
        expect(
            keep([
                at('2030-01-12T12:00:00Z'),
                at('2030-01-13T13:00:00Z'),
            ]).map((p) => p.start)
        ).toEqual(['2030-01-12T12:00:00Z']);
    });

    it('keeps everything the provider sends ahead unless 3 days', () => {
        const keep = createEpgImportWindowFilter(7, now);
        expect(keep([at('2030-01-25T12:00:00Z')])).toHaveLength(1);
        expect(keep([at('2030-02-05T12:00:00Z')])).toHaveLength(0);
    });

    it('keeps the archive depth back and drops older programmes', () => {
        const keep = createEpgImportWindowFilter(3, now, 7);
        expect(keep([at('2030-01-02T12:00:00Z')])).toHaveLength(0);
        expect(keep([at('2030-01-04T12:00:00Z')])).toHaveLength(1);
    });

    it('keeps 3 days back by default (no archive)', () => {
        const keep = createEpgImportWindowFilter(7, now);
        expect(keep([at('2030-01-06T12:00:00Z')])).toHaveLength(0);
        expect(keep([at('2030-01-08T12:00:00Z')])).toHaveLength(1);
    });

    it('keeps programmes whose start does not parse', () => {
        const keep = createEpgImportWindowFilter(3, now);
        expect(keep([{ start: 'garbage', stop: '' }])).toHaveLength(1);
    });
});
