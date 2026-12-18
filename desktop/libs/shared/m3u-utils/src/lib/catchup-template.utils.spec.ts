import {
    buildM3uCatchupUrl,
    canBuildM3uCatchup,
    fillCatchupTemplate,
} from './catchup-template.utils';

const start = Date.UTC(2030, 0, 2, 20, 0, 0);
const end = start + 3600_000;
const now = start + 7200_000;
const s = Math.floor(start / 1000);

describe('catchup templates (Android CatchupUrl port)', () => {
    it('fills Kodi placeholders', () => {
        expect(
            fillCatchupTemplate(
                'http://h.example.test/a?utc={utc}&lutc={lutc}&d={duration:60}&day={Y}{m}{d}',
                start,
                end,
                now
            )
        ).toBe(
            `http://h.example.test/a?utc=${s}&lutc=${s + 7200}&d=60&day=20300102`
        );
        expect(fillCatchupTemplate('${start}-${end}', start, end, now)).toBe(
            `${s}-${s + 3600}`
        );
        expect(fillCatchupTemplate('${(b)yyyyMMddHHmm}', start, end, now)).toBe(
            '203001022000'
        );
    });

    it('appends a query template to the live URL', () => {
        expect(
            buildM3uCatchupUrl(
                'http://h.example.test/ch/index.m3u8?token=x',
                'append',
                '?utc={utc}&lutc={lutc}',
                start,
                end,
                now
            )
        ).toBe(
            `http://h.example.test/ch/index.m3u8?token=x&utc=${s}&lutc=${s + 7200}`
        );
    });

    it('builds Flussonic archive URLs without a template', () => {
        expect(
            buildM3uCatchupUrl(
                'http://h.example.test/ch/index.m3u8?token=x',
                'flussonic',
                '',
                start,
                end,
                now
            )
        ).toBe(`http://h.example.test/ch/timeshift_abs-${s}.m3u8?token=x`);
        expect(
            buildM3uCatchupUrl(
                'http://h.example.test/ch/mpegts',
                'fs',
                '',
                start,
                end,
                now
            )
        ).toBe(`http://h.example.test/ch/archive-${s}-3600.ts`);
    });

    it('does not offer archive for a non-http stream without template', () => {
        expect(canBuildM3uCatchup('udp://239.0.0.1:1234', '', '')).toBe(false);
        expect(
            canBuildM3uCatchup('http://h.example.test/ch/index.m3u8', 'flussonic', '')
        ).toBe(true);
    });
});
