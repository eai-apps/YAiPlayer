import { inject, Injectable } from '@angular/core';
import { DataService } from '@iptvnator/services';
import {
    PlaylistMeta,
    StalkerPortalActions,
} from '@iptvnator/shared/interfaces';
import { StalkerPortalRepairService } from './stalker-portal-repair.service';
import {
    hasStalkerSeasonTag,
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
        const rawTitle = [item.yai_base_title, item.name, item.o_name].find(
            (value): value is string => typeof value === 'string' && !!value
        );
        const seasonal =
            !!item.yai_seasons?.length ||
            hasStalkerSeasonTag(item.name) ||
            hasStalkerSeasonTag(item.o_name);
        const base = stalkerSeriesBaseTitle(rawTitle);
        if (!seasonal || !base) return [];
        const category = String(item.category_id ?? '*') || '*';
        const rows: StalkerSeasonRowLike[] = [];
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
                search: base,
                p: String(page),
                JsHttpRequest: '1-xml',
            });
            const data = response?.js?.data;
            if (!Array.isArray(data) || data.length === 0) break;
            rows.push(...data);
            const total = Number(response?.js?.total_items ?? 0);
            if (!total || rows.length >= total) break;
        }
        return siblingSeasonsFromRows(rows, base);
    }
}
