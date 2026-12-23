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
/** A guard, not a window: reading stops where the portal's guide ends. */
const MAX_DAYS_EACH_WAY = 30;
const DAYS_PER_ROUND = 2;
/** This many days in a row with nothing new end a direction. */
const EMPTY_DAYS_END = 2;
const CACHE_MS = 10 * 60 * 1000;
const BACK_KEY = 'yai-stalker-guide-back';

/** Past days of a portal's guide to read; 0 = all the portal has. */
export function stalkerGuideBackDays(): number {
    try {
        const days = Number(localStorage.getItem(BACK_KEY));
        return [3, 7, 14].includes(days) ? days : 0;
    } catch {
        return 0;
    }
}

export function setStalkerGuideBackDays(days: number): void {
    try {
        localStorage.setItem(BACK_KEY, String(days));
    } catch {
        /* storage is only a convenience */
    }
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
    /** Only the channel opened last is still being read. */
    private latest = '';

    clear(): void {
        this.cache.clear();
        this.revision.update((value) => value + 1);
    }

    /**
     * Reads everything the portal has for the channel, forward and back.
     * `publish` gets the growing list, so today shows up first.
     */
    async load(
        playlist: PlaylistMeta,
        channelId: string,
        publish: (programs: EpgProgram[]) => void
    ): Promise<void> {
        const key = `${playlist._id}|${channelId}`;
        this.latest = key;
        const cached = this.cache.get(key);
        if (cached && Date.now() - cached.at < CACHE_MS) {
            publish(cached.programs);
            return;
        }
        const revision = this.revision();
        const stale = () => revision !== this.revision() || this.latest !== key;
        const byStart = new Map<number, EpgProgram>();
        const sorted = () =>
            [...byStart.entries()]
                .sort(([a], [b]) => a - b)
                .map(([, program]) => program);
        let failed = false;
        /** How many programmes the day added. */
        const read = async (offset: number): Promise<number> => {
            const before = byStart.size;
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
            return byStart.size - before;
        };

        // Today empty or failed: the portal has no day tables.
        if ((await read(0)) === 0 || stale()) return;
        publish(sorted());

        const directions = [1, -1].map((step) => ({
            step,
            next: 1,
            empty: 0,
            last:
                (step < 0 && stalkerGuideBackDays()) || MAX_DAYS_EACH_WAY,
        }));
        const open = (direction: (typeof directions)[number]) =>
            direction.empty < EMPTY_DAYS_END &&
            direction.next <= direction.last;
        while (directions.some(open)) {
            // One day at a time within a direction keeps the count of
            // empty days in calendar order; the two directions run together.
            for (let i = 0; i < DAYS_PER_ROUND; i++) {
                await Promise.all(
                    directions.filter(open).map(async (direction) => {
                        const added = await read(
                            direction.step * direction.next++
                        );
                        direction.empty = added ? 0 : direction.empty + 1;
                    })
                );
                if (stale()) return;
            }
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
