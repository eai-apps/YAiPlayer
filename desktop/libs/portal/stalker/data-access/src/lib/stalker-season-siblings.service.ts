import { inject, Injectable } from '@angular/core';
import { DataService } from '@iptvnator/services';
import {
    PlaylistMeta,
    StalkerPortalActions,
} from '@iptvnator/shared/interfaces';
import { StalkerPortalRepairService } from './stalker-portal-repair.service';
import {
    fromVodSeriesCategoryId,
    hasStalkerSeasonTag,
    stalkerSeasonSearchQueries,
    siblingSeasonsFromRows,
    stalkerSeriesBaseTitle,
    type StalkerGroupedSeason,
    type StalkerSeasonRowLike,
} from './stalker-season-grouping';
import { StalkerSessionService } from './stalker-session.service';
import { executeStalkerRequest } from './stores/utils/stalker-request.utils';

const MAX_PAGES = 3;

/**
 * Finds every season row of a show by searching its base title in its own
 * film category, as the STB menu (and the Android player) does: seasons of
 * one show are often on different catalogue pages.
 */
@Injectable({ providedIn: 'root' })
export class StalkerSeasonSiblingsService {
    private readonly deps = {
        dataService: inject(DataService),
        stalkerSession: inject(StalkerSessionService),
        portalRepair: inject(StalkerPortalRepairService),
    };

    async find(
        playlist: PlaylistMeta | null | undefined,
        item: StalkerSeasonRowLike | null | undefined
    ): Promise<StalkerGroupedSeason[]> {
        if (!playlist?.portalUrl || !item) return [];
        // The series card hands over a detail object whose titles live in
        // `info` (name/o_name), not on the row itself.
        const info = (item as { info?: { name?: unknown; o_name?: unknown } })
            .info;
        if (info) {
            item = {
                ...item,
                name: item.name || info.name,
                o_name: item.o_name || info.o_name,
            };
        }
        const rawTitle = [item.yai_base_title, item.name, item.o_name].find(
            (value): value is string => typeof value === 'string' && !!value
        );
        const seasonal =
            !!item.yai_seasons?.length ||
            hasStalkerSeasonTag(item.name) ||
            hasStalkerSeasonTag(item.o_name);
        const base = stalkerSeriesBaseTitle(rawTitle);
        if (!seasonal || !base) {
            console.warn(
                `[stalker] seasons: not searched (tagged=${seasonal} base="${base}") title="${String(rawTitle ?? '').slice(0, 80)}" category=${String(item.category_id ?? '')}`
            );
            return [];
        }
        const rawCategory = String(item.category_id ?? '*') || '*';
        const category = fromVodSeriesCategoryId(rawCategory) ?? rawCategory;
        const rows: StalkerSeasonRowLike[] = [];
        const seen = new Set<string>();
        // Full title first, then shorter forms (bilingual titles, subtitles),
        // as Android does; stop at the first query that finds other seasons.
        for (const query of stalkerSeasonSearchQueries(rawTitle ?? base)) {
            for (let page = 1; page <= MAX_PAGES; page += 1) {
                const response = await executeStalkerRequest<{
                    js?: { data?: StalkerSeasonRowLike[]; total_items?: number };
                }>(this.deps, playlist, {
                    action: StalkerPortalActions.GetOrderedList,
                    type: 'vod',
                    category,
                    genre: '0',
                    fav: '0',
                    sortby: 'added',
                    search: query,
                    p: String(page),
                    JsHttpRequest: '1-xml',
                }).catch(() => null);
                const data = response?.js?.data;
                if (!Array.isArray(data) || data.length === 0) break;
                for (const row of data) {
                    const key = String(row.id ?? '');
                    if (key && seen.has(key)) continue;
                    seen.add(key);
                    rows.push(row);
                }
                const total = Number(response?.js?.total_items ?? 0);
                if (!total || data.length >= total) break;
            }
            if (siblingSeasonsFromRows(rows, base).length > 1) break;
        }
        const found = siblingSeasonsFromRows(rows, base);
        console.warn(
            `[stalker] seasons: base="${base.slice(0, 60)}" category=${category} rows=${rows.length} seasons=${found.length} titles=${rows
                .slice(0, 6)
                .map((row) => String(row.name ?? '').slice(0, 50))
                .join(' | ')}`
        );
        return found;
    }
}
