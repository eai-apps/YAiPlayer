import { TestBed } from '@angular/core/testing';
import { DataService } from '@iptvnator/services';
import type { EpgProgram, PlaylistMeta } from '@iptvnator/shared/interfaces';
import { StalkerDayEpgService } from './stalker-day-epg.service';
import { StalkerPortalRepairService } from './stalker-portal-repair.service';
import { StalkerSessionService } from './stalker-session.service';
import * as request from './stores/utils/stalker-request.utils';

describe('StalkerDayEpgService', () => {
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
            (value) => (programs = value)
        );

        expect(programs.map((program) => program.title)).toEqual(['p1', 'p2']);
        // Today, then two days with nothing new in each direction.
        expect(send).toHaveBeenCalledTimes(10);
        send.mockRestore();
    });

    it('follows the portal guide as far as it goes, both ways', async () => {
        const dayMs = 24 * 60 * 60 * 1000;
        const noon = new Date();
        noon.setHours(12, 0, 0, 0);
        const send = jest
            .spyOn(request, 'executeStalkerRequest')
            .mockImplementation(async (_deps, _playlist, params) => {
                const date = (params as { date: string }).date;
                const offset = Math.round(
                    (Date.parse(`${date}T12:00:00`) - noon.getTime()) / dayMs
                );
                const start = Math.floor(noon.getTime() / 1000) + offset * 86400;
                return {
                    js: {
                        data:
                            offset >= -14 && offset <= 9
                                ? [
                                      {
                                          name: `d${offset}`,
                                          start_timestamp: start,
                                          stop_timestamp: start + 500,
                                      },
                                  ]
                                : [],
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
            { _id: 'b' } as PlaylistMeta,
            '1',
            (value) => (programs = value)
        );

        expect(programs).toHaveLength(24);
        expect(programs[0].title).toBe('d-14');
        expect(programs[23].title).toBe('d9');
        send.mockRestore();
    });
});
