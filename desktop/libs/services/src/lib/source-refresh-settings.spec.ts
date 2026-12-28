import {
    saveSourceRefreshSettings,
    sourceRefreshDue,
    sourceRefreshSettings,
} from './source-refresh-settings';

const HOUR = 3600_000;
const NOW = 1_800_000_000_000;

describe('source refresh settings', () => {
    beforeEach(() => localStorage.clear());

    it('keeps the part the site did not send', () => {
        saveSourceRefreshSettings('a', { playlist: 'HOURS_6', epg: 'STARTUP' });
        saveSourceRefreshSettings('a', { playlist: 'OFF' });
        expect(sourceRefreshSettings('a')).toEqual({ playlist: 'OFF', epg: 'STARTUP' });
        expect(sourceRefreshSettings('b')).toBeNull();
    });

    it('knows when a refresh is due', () => {
        expect(sourceRefreshDue('OFF', 0, 'k', NOW)).toBe(false);
        expect(sourceRefreshDue('HOURS_6', NOW - 5 * HOUR, 'k', NOW)).toBe(false);
        expect(sourceRefreshDue('HOURS_6', NOW - 6 * HOUR, 'k', NOW)).toBe(true);
        expect(sourceRefreshDue('MANUAL:2', NOW - 47 * HOUR, 'k', NOW)).toBe(false);
        expect(sourceRefreshDue('MANUAL:2', NOW - 48 * HOUR, 'k', NOW)).toBe(true);
        expect(sourceRefreshDue('STARTUP', NOW - HOUR, 'once', NOW)).toBe(true);
        expect(sourceRefreshDue('STARTUP', NOW - HOUR, 'once', NOW)).toBe(false);
    });
});
