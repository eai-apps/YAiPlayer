import { Injectable, Injector, inject } from '@angular/core';
import { resolveChannelEpgLookupKey } from '@iptvnator/m3u-state';
import { PlaylistEpgToolsService } from '@iptvnator/playlist/shared/ui';
import { StalkerItvCacheService } from '@iptvnator/portal/stalker/data-access';
import { PlaylistsService } from '@iptvnator/services';
import type { Channel, PlaylistMeta } from '@iptvnator/shared/interfaces';
import { firstValueFrom } from 'rxjs';
import {
    portalGuideChannelsKey,
    portalGuideDateKey,
} from './stalker-sync.service';

const REPORTED_PREFIX = 'yai.source.reported.';

function stored(key: string): number | undefined {
    const value = Number(localStorage.getItem(key));
    return Number.isFinite(value) && value > 0 ? value : undefined;
}

/** A report must never compete with a picture that is playing. */
function isPlaying(): boolean {
    return Array.from(document.querySelectorAll('video')).some(
        (video) => !video.paused && !video.ended
    );
}

/** Tells the account what the open source holds (SYNC_API §17, source_status). */
@Injectable({ providedIn: 'root' })
export class SourceReportService {
    private readonly injector = inject(Injector);

    async report(playlist: PlaylistMeta): Promise<void> {
        const bridge = window.electron?.yaiAccount;
        if (typeof bridge !== 'function' || isPlaying()) return;
        const id = playlist._id;
        const playlistAt = playlist.updateDate || undefined;
        const urls = this.guideUrls(playlist);
        const epgAt = playlist.macAddress
            ? stored(portalGuideDateKey(id))
            : urls.reduce<number | undefined>(
                  (latest, url) =>
                      Math.max(latest ?? 0, stored(`yai.epg.fetchedAt:${url}`) ?? 0) ||
                      undefined,
                  undefined
              );
        // Nothing was refreshed since the last report: do not read anything.
        const signature = `${playlistAt ?? ''}|${epgAt ?? ''}`;
        if (localStorage.getItem(REPORTED_PREFIX + id) === signature) return;
        const contents = await this.contents(playlist, urls, epgAt);
        if (!contents) return;
        const result = await bridge({
            cmd: 'report',
            stats: { localId: id, playlistAt, epgAt, ...contents },
        });
        if (result?.result === 'sent' || result?.result === 'unchanged') {
            localStorage.setItem(REPORTED_PREFIX + id, signature);
        }
    }

    private guideUrls(playlist: PlaylistMeta): string[] {
        const tools = this.injector.get(PlaylistEpgToolsService);
        return [
            ...new Set([
                ...tools.epgUrlsOf(playlist),
                ...(playlist.manualEpgUrls ?? []),
            ]),
        ];
    }

    private async contents(
        playlist: PlaylistMeta,
        epgSourceUrls: string[],
        epgAt: number | undefined
    ) {
        if (playlist.macAddress) {
            const channels = this.injector
                .get(StalkerItvCacheService)
                .getChannels(playlist);
            if (!channels?.length) return null;
            const guided = stored(portalGuideChannelsKey(playlist._id));
            return {
                channels: channels.map((channel) =>
                    String((channel as { name?: string }).name ?? '')
                ),
                withEpg:
                    epgAt && guided
                        ? Math.min(guided, channels.length)
                        : undefined,
            };
        }
        // Xtream catalogues are in the database: the main process reads them.
        if (playlist.serverUrl) {
            return { fromCatalogue: true, epgSourceUrls };
        }
        const full = await firstValueFrom(
            this.injector.get(PlaylistsService).getPlaylist(playlist._id)
        );
        const items = (full?.playlist?.items ?? []) as Channel[];
        if (!items.length) return null;
        return {
            channels: items.map((channel) => channel.name ?? ''),
            channelKeys: epgAt
                ? items.map((channel) => resolveChannelEpgLookupKey(channel) ?? '')
                : undefined,
            epgSourceUrls,
        };
    }
}
