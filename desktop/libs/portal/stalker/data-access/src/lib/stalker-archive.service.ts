import { inject, Injectable } from '@angular/core';
import { DataService } from '@iptvnator/services';
import {
    PlaylistMeta,
    ResolvedPortalPlayback,
    STALKER_MAG_USER_AGENT,
} from '@iptvnator/shared/interfaces';
import { StalkerPortalRepairService } from './stalker-portal-repair.service';
import { StalkerSessionService } from './stalker-session.service';
import {
    buildStalkerExternalPlaybackHeaders,
    getStalkerPortalOrigin,
    isCrossOriginStalkerStream,
} from './stalker-live-playback.utils';
import { resolveStalkerPlaybackUrl } from './stores/utils/stalker-playback-command.utils';
import { executeStalkerRequest } from './stores/utils/stalker-request.utils';

/** A channel row as the portal lists it; any of the flags means archive. */
export interface StalkerArchiveChannel {
    id?: unknown;
    name?: unknown;
    enable_tv_archive?: unknown;
    archive?: unknown;
    tv_archive?: unknown;
    tv_archive_duration?: unknown;
    logo?: unknown;
}

/**
 * Days of archive of a Stalker channel. Ministra marks it with
 * `enable_tv_archive` / `archive` (Xtream's `tv_archive` is accepted too) and
 * gives the depth in HOURS (`tv_archive_duration` 24, 48, 72, 168). Without a
 * duration a week is assumed, as on the Android player.
 */
export function stalkerChannelArchiveDays(
    channel: StalkerArchiveChannel | null | undefined
): number {
    if (!channel) return 0;
    const flagged = ['enable_tv_archive', 'archive', 'tv_archive'].some(
        (key) =>
            (Number((channel as Record<string, unknown>)[key]) || 0) > 0
    );
    if (!flagged) return 0;
    const raw = Number(channel.tv_archive_duration);
    if (!Number.isFinite(raw) || raw <= 0) return 7;
    return raw < 24 ? Math.round(raw) : Math.max(1, Math.floor(raw / 24));
}

interface ArchiveRow {
    id?: unknown;
    start_timestamp?: unknown;
    stop_timestamp?: unknown;
}

interface ArchivePage {
    js?: {
        data?: ArchiveRow[];
        total_items?: unknown;
        max_page_items?: unknown;
        cmd?: string;
        error?: string;
    };
}

/** Tolerance between our guide and the portal's own listing. */
const MATCH_TOLERANCE_MS = 15 * 60 * 1000;
const MAX_PAGES = 12;

function localDate(ms: number): string {
    const date = new Date(ms);
    const pad = (value: number) => String(value).padStart(2, '0');
    return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`;
}

/**
 * Plays a past programme of a Stalker channel. The archive command needs the
 * portal's own programme id, which only its per-day guide table
 * (`get_simple_data_table`) knows: that day is read (pages in time order,
 * binary searched), the row covering the start is taken, and
 * `create_link&type=tv_archive&cmd=auto /media/<id>.mpg` mints the URL.
 */
@Injectable({ providedIn: 'root' })
export class StalkerArchiveService {
    private readonly deps = {
        dataService: inject(DataService),
        stalkerSession: inject(StalkerSessionService),
        portalRepair: inject(StalkerPortalRepairService),
    };

    async resolve(
        playlist: PlaylistMeta | null | undefined,
        channel: StalkerArchiveChannel,
        startMs: number,
        title: string
    ): Promise<ResolvedPortalPlayback> {
        if (!playlist?.portalUrl || !playlist.macAddress) {
            throw new Error('nothing_to_play');
        }
        const channelId = String(channel.id ?? '');
        const programmeId = await this.programmeId(playlist, channelId, startMs);
        const cmd = programmeId
            ? `auto /media/${programmeId}.mpg`
            : `auto /media/${channelId}_${Math.floor(startMs / 1000)}_3600.mpg`;
        const response = await executeStalkerRequest<ArchivePage>(
            this.deps,
            playlist,
            {
                action: 'create_link',
                type: 'tv_archive',
                cmd,
                disable_ad: '0',
                download: '0',
                JsHttpRequest: '1-xml',
            }
        );
        if (response?.js?.error) throw new Error(response.js.error);
        const effective = this.deps.portalRepair.applyOverride(playlist);
        const streamUrl = resolveStalkerPlaybackUrl(
            effective.portalUrl ?? '',
            cmd,
            response?.js?.cmd ?? ''
        );
        if (!streamUrl) throw new Error('nothing_to_play');

        const token = this.deps.stalkerSession.getCachedToken(playlist._id);
        const headers = buildStalkerExternalPlaybackHeaders(
            playlist,
            token,
            streamUrl
        );
        const crossOrigin = isCrossOriginStalkerStream(playlist, streamUrl);
        const portalOrigin = getStalkerPortalOrigin(playlist);
        return {
            streamUrl,
            requiresFreshStreamUrl: true,
            title,
            thumbnail: typeof channel.logo === 'string' ? channel.logo : null,
            headers,
            userAgent:
                headers['User-Agent'] ||
                playlist.userAgent ||
                STALKER_MAG_USER_AGENT,
            referer: crossOrigin
                ? undefined
                : playlist.referrer || portalOrigin,
            origin: crossOrigin ? undefined : playlist.origin || portalOrigin,
        };
    }

    private async page(
        playlist: PlaylistMeta,
        channelId: string,
        date: string,
        page: number
    ): Promise<{ rows: { id: string; start: number; stop: number }[]; total: number; per: number }> {
        const response = await executeStalkerRequest<ArchivePage>(
            this.deps,
            playlist,
            {
                type: 'epg',
                action: 'get_simple_data_table',
                ch_id: channelId,
                date,
                p: String(page),
                JsHttpRequest: '1-xml',
            }
        );
        const rows = (Array.isArray(response?.js?.data) ? response.js.data : [])
            .map((row) => ({
                id: String(row.id ?? ''),
                start: Number(row.start_timestamp) * 1000,
                stop: Number(row.stop_timestamp) * 1000,
            }))
            .filter(
                (row) =>
                    row.id &&
                    Number.isFinite(row.start) &&
                    Number.isFinite(row.stop) &&
                    row.start > 0
            );
        return {
            rows,
            total: Number(response?.js?.total_items) || rows.length,
            per: Number(response?.js?.max_page_items) || rows.length,
        };
    }

    private async programmeId(
        playlist: PlaylistMeta,
        channelId: string,
        startMs: number
    ): Promise<string | null> {
        const date = localDate(startMs);
        let nearest: { id: string; start: number } | null = null;
        const consider = (rows: { id: string; start: number; stop: number }[]) => {
            for (const row of rows) {
                if (startMs >= row.start && startMs < row.stop) return row.id;
                if (
                    !nearest ||
                    Math.abs(row.start - startMs) < Math.abs(nearest.start - startMs)
                ) {
                    nearest = row;
                }
            }
            return null;
        };
        try {
            const first = await this.page(playlist, channelId, date, 1);
            if (first.rows.length === 0) return null;
            const hit = consider(first.rows);
            if (hit) return hit;
            const pages = Math.min(
                MAX_PAGES,
                Math.ceil(first.total / Math.max(1, first.per))
            );
            let low = 2;
            let high = pages;
            while (low <= high) {
                const mid = Math.floor((low + high) / 2);
                const result = await this.page(playlist, channelId, date, mid);
                if (result.rows.length === 0) break;
                const found = consider(result.rows);
                if (found) return found;
                if (startMs < result.rows[0].start) high = mid - 1;
                else if (startMs >= result.rows[result.rows.length - 1].stop)
                    low = mid + 1;
                else break;
            }
        } catch {
            return null;
        }
        const best = nearest as { id: string; start: number } | null;
        return best && Math.abs(best.start - startMs) <= MATCH_TOLERANCE_MS
            ? best.id
            : null;
    }
}
