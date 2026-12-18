import { Injectable, inject } from '@angular/core';
import { DataService } from '@iptvnator/services';
import type { PlaylistMeta } from '@iptvnator/shared/interfaces';
import { StalkerPortalRepairService } from './stalker-portal-repair.service';
import { StalkerSessionService } from './stalker-session.service';
import { executeStalkerRequest, StalkerRequestDeps } from './stores/utils';

/**
 * Names of a portal's live genres («Кино», «Спорт»…), by genre id — what the
 * Android favourites hub groups channels by. Read once per portal and kept for
 * the session; a portal that does not answer gives an empty map.
 */
@Injectable({ providedIn: 'root' })
export class StalkerGenreNamesService {
    private readonly deps: StalkerRequestDeps = {
        dataService: inject(DataService),
        stalkerSession: inject(StalkerSessionService),
        portalRepair: inject(StalkerPortalRepairService),
    };
    private readonly cache = new Map<string, Promise<Map<string, string>>>();

    names(playlist: PlaylistMeta): Promise<Map<string, string>> {
        const key = playlist._id;
        let pending = this.cache.get(key);
        if (!pending) {
            pending = this.load(playlist).then((map) => {
                // An empty answer is retried on the next call.
                if (map.size === 0) this.cache.delete(key);
                return map;
            });
            this.cache.set(key, pending);
        }
        return pending;
    }

    private async load(playlist: PlaylistMeta): Promise<Map<string, string>> {
        const map = new Map<string, string>();
        try {
            const response = await Promise.race([
                executeStalkerRequest<{ js?: unknown }>(this.deps, playlist, {
                    action: 'get_genres',
                    type: 'itv',
                }),
                new Promise<never>((_, reject) =>
                    setTimeout(() => reject(new Error('timeout')), 6000)
                ),
            ]);
            const js = response?.js as unknown;
            const rows = Array.isArray(js)
                ? js
                : Array.isArray((js as { data?: unknown })?.data)
                  ? ((js as { data: unknown[] }).data as unknown[])
                  : [];
            for (const row of rows) {
                const r = row as Record<string, unknown> | null;
                const id = String(r?.['id'] ?? '').trim();
                const title = String(r?.['title'] ?? r?.['name'] ?? '').trim();
                if (id && title && id !== '*') map.set(id, title);
            }
        } catch {
            // Names are decoration: favourites still show without them.
        }
        return map;
    }
}
