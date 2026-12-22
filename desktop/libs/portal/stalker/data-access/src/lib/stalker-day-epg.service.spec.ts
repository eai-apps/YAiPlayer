import { TestBed } from '@angular/core/testing';
import { DataService } from '@iptvnator/services';
import type { EpgProgram, PlaylistMeta } from '@iptvnator/shared/interfaces';
import { StalkerDayEpgService, stalkerGuideDays } from './stalker-day-epg.service';
import { StalkerPortalRepairService } from './stalker-portal-repair.service';
import { StalkerSessionService } from './stalker-session.service';
import * as request from './stores/utils/stalker-request.utils';

describe('StalkerDayEpgService', () => {
    it('reads today first, then at least three days back and two ahead', () => {
        expect(stalkerGuideDays(0)).toEqual([0, 1, -1, 2, -2, -3]);
        expect(stalkerGuideDays(30)).toHaveLength(10);
    });

    it('reads every page of every day and keeps one row per start', async () => {
        const send = jest
            .spyOn(request, 'executeStalkerRequest')
            .mockImplementation(async (_deps, _playlist, params) => {
                const page = Number((params as { p: string }).p);
                const start = page * 1000;
                return {
                    js: {
                        total_items: 2,
                        data: [
                            {
                                name: `p${page}`,
                                start_timestamp: start,
                                stop_timestamp: start + 500,
                            },
                        ],
                    },
                } as never;
            });
        TestBed.configureTestingModule({
            providers: [
                { provide: DataService, useValue: {} },
                { provide: StalkerSessionService, useValue: {} },
                { provide: StalkerPortalRepairService, useValue: {} },
            ],
        });
        let programs: EpgProgram[] = [];

        await TestBed.inject(StalkerDayEpgService).load(
            { _id: 'a' } as PlaylistMeta,
            '1',
            0,
            (value) => (programs = value)
        );

        expect(programs.map((program) => program.title)).toEqual(['p1', 'p2']);
        expect(send).toHaveBeenCalledTimes(12);
        send.mockRestore();
    });
});
