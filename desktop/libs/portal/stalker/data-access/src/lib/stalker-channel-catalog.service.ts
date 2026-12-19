import { Injectable, inject } from '@angular/core';
import { DataService } from '@iptvnator/services';
import type { PlaylistMeta } from '@iptvnator/shared/interfaces';
import { StalkerPortalRepairService } from './stalker-portal-repair.service';
import { StalkerSessionService } from './stalker-session.service';
import { executeStalkerRequest, StalkerRequestDeps } from './stores/utils';
import { absoluteStalkerLogo } from './stores/utils/stalker-content-mappers';

/** The catalogue fields a favourite from another device does not carry. */
export interface StalkerChannelRow {
    id?: string | number;
    cmd?: string;
    tv_genre_id?: string | number;
    category_id?: string | number;
    enable_tv_archive?: unknown;
    tv_archive?: unknown;
    archive?: unknown;
    tv_archive_duration?: unknown;
    xmltv_id?: string;
    logo?: string;
    name?: string;
}

/** Key under which a row is also found by its (normalised) channel name. */
export function stalkerCatalogNameKey(name: unknown): string {
    return (
        'name:' +
        String(name ?? '')
            .toLowerCase()
            .replace(/\s+/g, ' ')
            .trim()
    );
}

const FIELDS: (keyof StalkerChannelRow)[] = [
    'cmd',
    'tv_genre_id',
    'enable_tv_archive',
    'tv_archive',
    'archive',
    'tv_archive_duration',
    'xmltv_id',
    'logo',
];

/**
 * The portal's whole live channel list by channel id, read once per portal and
 * kept for the session. Favourites that arrive from the set-top boxes hold only
 * an id and a name; their genre, archive flag and command come from here, the
 * same row the channel list shows. A portal that does not answer gives an empty
 * map (retried on the next call).
 */
@Injectable({ providedIn: 'root' })
export class StalkerChannelCatalogService {
    private readonly deps: StalkerRequestDeps = {
        dataService: inject(DataService),
        stalkerSession: inject(StalkerSessionService),
        portalRepair: inject(StalkerPortalRepairService),
    };
    private readonly cache = new Map<
        string,
        Promise<Map<string, StalkerChannelRow>>
    >();

    channels(playlist: PlaylistMeta): Promise<Map<string, StalkerChannelRow>> {
        const key = playlist._id;
        let pending = this.cache.get(key);
        if (!pending) {
            pending = this.load(playlist).then((map) => {
                if (map.size === 0) this.cache.delete(key);
                return map;
            });
            this.cache.set(key, pending);
        }
        return pending;
    }

    /** `item` with the catalogue's genre/archive/command filled in where it has none. */
    static fill<T extends Record<string, unknown>>(
        item: T,
        row: StalkerChannelRow | undefined
    ): T {
        if (!row) return item;
        const out: Record<string, unknown> = { ...item };
        for (const field of FIELDS) {
            const have = out[field];
            if (
                (have === undefined || have === null || have === '') &&
                row[field] !== undefined
            )
                out[field] = row[field];
        }
        return out as T;
    }

    private async load(
        playlist: PlaylistMeta
    ): Promise<Map<string, StalkerChannelRow>> {
        const map = new Map<string, StalkerChannelRow>();
        try {
            const response = await Promise.race([
                executeStalkerRequest<{ js?: unknown }>(this.deps, playlist, {
                    action: 'get_all_channels',
                    type: 'itv',
                }),
                new Promise<never>((_, reject) =>
                    setTimeout(() => reject(new Error('timeout')), 25000)
                ),
            ]);
            const js = response?.js as unknown;
            const rows = Array.isArray(js)
                ? js
                : Array.isArray((js as { data?: unknown })?.data)
                  ? ((js as { data: unknown[] }).data as unknown[])
                  : [];
            for (const row of rows) {
                const r = row as StalkerChannelRow | null;
                const id = String(r?.id ?? '').trim();
                if (!r || !id) continue;
                if (typeof r.logo === 'string' && r.logo.trim()) {
                    r.logo = absoluteStalkerLogo(
                        playlist.portalUrl ?? '',
                        r.logo
                    );
                }
                map.set(id, r);
                const nameKey = stalkerCatalogNameKey(r.name);
                if (nameKey !== 'name:' && !map.has(nameKey))
                    map.set(nameKey, r);
            }
            console.warn(
                `[stalker] channel catalog: ${rows.length} rows for favorites`
            );
        } catch {
            // Decoration only: favourites still show without it.
        }
        return map;
    }
}
