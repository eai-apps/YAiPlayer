import {
    applySiteSettings,
    clearSiteSchedules,
    isRefreshDue,
    parseRefreshMode,
    readSourceSchedule,
} from './source-schedule';

describe('source schedule', () => {
    beforeEach(() => localStorage.clear());

    it('takes the nearest known mode and ignores unknown ones', () => {
        expect(parseRefreshMode('HOURS_8', 'playlist')).toBe('HOURS_6');
        expect(parseRefreshMode('HOURS_48', 'epg')).toBe('HOURS_48');
        expect(parseRefreshMode('MANUAL:500', 'epg')).toBe('MANUAL:99');
        expect(parseRefreshMode('WEEKLY', 'epg')).toBeUndefined();
    });

    it('applies a site revision once and keeps a later device choice', () => {
        const site = { rev: 4, playlistRefresh: 'HOURS_12' };
        expect(applySiteSettings('a', site)).toBe(true);
        clearSiteSchedules();
        expect(applySiteSettings('a', site)).toBe(false);
        expect(readSourceSchedule('a').playlist).toBeUndefined();
    });

    it('is due by interval or once per start', () => {
        expect(isRefreshDue('STARTUP', 0, false)).toBe(true);
        expect(isRefreshDue('STARTUP', 0, true)).toBe(false);
        expect(isRefreshDue('HOURS_6', 0, false, 6 * 3_600_000)).toBe(true);
        expect(isRefreshDue('MANUAL:2', 1, false, 3_600_000)).toBe(false);
        expect(isRefreshDue('OFF', 0, false)).toBe(false);
    });
});
