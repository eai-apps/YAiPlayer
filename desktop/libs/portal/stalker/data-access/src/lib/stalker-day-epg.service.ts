import { inject, Injectable, signal } from '@angular/core';
import { DataService } from '@iptvnator/services';
import { EpgProgram, PlaylistMeta } from '@iptvnator/shared/interfaces';
import { StalkerPortalRepairService } from './stalker-portal-repair.service';
import { StalkerSessionService } from './stalker-session.service';
import { executeStalkerRequest } from './stores/utils/stalker-request.utils';

interface DayRow {
    name?: unknown;
    descr?: unknown;
    start_timestamp?: unknown;
    stop_timestamp?: unknown;
}

interface DayPage {
    js?: {
        data?: DayRow[];
        total_items?: unknown;
        max_page_items?: unknown;
    };
}

const MAX_PAGES = 12;
const PARALLEL_DAYS = 3;
const CACHE_MS = 10 * 60 * 1000;

/** Calendar days to read: today first, then the near ones. */
export function stalkerGuideDays(archiveDays: number): number[] {
    const back = Math.min(7, Math.max(3, archiveDays));
    return [0, 1, -1, 2, ...Array.from({ length: back - 1 }, (_, i) => -2 - i)];
}

function dayName(offset: number): string {
    const date = new Date();
    date.setDate(date.getDate() + offset);
    const pad = (value: number) => String(value).padStart(2, '0');
    return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`;
}

/**
 * The portal keeps whole days per channel (`get_simple_data_table`), while
 * its bulk guide may carry only the current programme. The Android player
 * reads the same day tables.
 */
@Injectable({ providedIn: 'root' })
export class StalkerDayEpgService {
    private readonly deps = {
        dataService: inject(DataService),
        stalkerSession: inject(StalkerSessionService),
        portalRepair: inject(StalkerPortalRepairService),
    };
    private readonly cache = new Map<
        string,
        { at: number; programs: EpgProgram[] }
    >();
    /** Bumped by a guide refresh, so the open channel is read again. */
    readonly revision = signal(0);

    clear(): void {
        this.cache.clear();
        this.revision.update((value) => value + 1);
    }

    /** `publish` gets the growing list, so today shows up first. */
    async load(
        playlist: PlaylistMeta,
        channelId: string,
        archiveDays: number,
        publish: (programs: EpgProgram[]) => void
    ): Promise<void> {
        const key = `${playlist._id}|${channelId}`;
        const cached = this.cache.get(key);
        if (cached && Date.now() - cached.at < CACHE_MS) {
            publish(cached.programs);
            return;
        }
        const revision = this.revision();
        const byStart = new Map<number, EpgProgram>();
        const sorted = () =>
            [...byStart.entries()]
                .sort(([a], [b]) => a - b)
                .map(([, program]) => program);
        const days = stalkerGuideDays(archiveDays);
        let failed = false;
        for (let i = 0; i < days.length; i += i ? PARALLEL_DAYS : 1) {
            const group = days.slice(i, i + (i ? PARALLEL_DAYS : 1));
            await Promise.all(
                group.map(async (offset) => {
                    try {
                        for (const row of await this.day(
                            playlist,
                            channelId,
                            dayName(offset)
                        )) {
                            const program = toProgram(row, channelId);
                            if (program) {
                                byStart.set(program.startTimestamp ?? 0, program);
                            }
                        }
                    } catch {
                        failed = true;
                    }
                })
            );
            if (revision !== this.revision()) return;
            // Today came back empty or failed: the portal has no day tables.
            if (i === 0 && byStart.size === 0) return;
            publish(sorted());
        }
        if (!failed) {
            this.cache.set(key, { at: Date.now(), programs: sorted() });
        }
    }

    private async day(
        playlist: PlaylistMeta,
        channelId: string,
        date: string
    ): Promise<DayRow[]> {
        const rows: DayRow[] = [];
        for (let page = 1; page <= MAX_PAGES; page++) {
            const response = await executeStalkerRequest<DayPage>(
                this.deps,
                playlist,
                {
                    type: 'epg',
                    action: 'get_simple_data_table',
                    ch_id: channelId,
                    date,
                    p: String(page),
                    JsHttpRequest: '1-xml',
                },
                { silent: true }
            );
            const data = Array.isArray(response?.js?.data)
                ? response.js.data
                : [];
            rows.push(...data);
            const total = Number(response?.js?.total_items) || rows.length;
            if (data.length === 0 || rows.length >= total) break;
        }
        return rows;
    }
}

function toProgram(row: DayRow, channelId: string): EpgProgram | null {
    const start = Number(row.start_timestamp);
    const stop = Number(row.stop_timestamp);
    const title = String(row.name ?? '').trim();
    if (!title || !(start > 0) || !(stop > start)) return null;
    return {
        start: new Date(start * 1000).toISOString(),
        stop: new Date(stop * 1000).toISOString(),
        channel: channelId,
        title,
        desc: String(row.descr ?? '') || null,
        category: null,
        startTimestamp: start,
        stopTimestamp: stop,
    };
}
