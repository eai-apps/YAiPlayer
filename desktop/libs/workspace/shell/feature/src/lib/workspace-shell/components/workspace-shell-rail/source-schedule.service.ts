import { Injectable, Injector, inject } from '@angular/core';
import { EpgRuntimeBridgeService } from '@iptvnator/epg/data-access';
import { markEpgFetched } from '@iptvnator/m3u-state';
import { PlaylistEpgToolsService } from '@iptvnator/playlist/shared/ui';
import { StalkerStore } from '@iptvnator/portal/stalker/data-access/store';
import {
    SettingsStore,
    applySiteSettings,
    isRefreshDue,
    readSourceSchedule,
    runSourceRefresher,
    writeSourceSchedule,
} from '@iptvnator/services';
import type { PlaylistMeta } from '@iptvnator/shared/interfaces';
import { SourceReportService } from './source-report.service';
import { StalkerSyncService } from './stalker-sync.service';

/** The playlist and its screen open first. */
export const SOURCE_OPEN_DELAY_MS = 20_000;
const CHECK_MS = 2 * 60 * 1000;

/**
 * Refreshes and reports the open source only. Other sources are never loaded
 * in the background.
 */
@Injectable({ providedIn: 'root' })
export class SourceScheduleService {
    private readonly injector = inject(Injector);
    private readonly startedPlaylist = new Set<string>();
    private readonly startedEpg = new Set<string>();
    private getPlaylist: () => PlaylistMeta | null = () => null;
    private openTimer: ReturnType<typeof setTimeout> | undefined;
    private openId = '';
    private interval: ReturnType<typeof setInterval> | undefined;
    private running = false;

    /** Called by the rail whenever the open source changes. */
    start(getPlaylist: () => PlaylistMeta | null): void {
        this.getPlaylist = getPlaylist;
        this.interval ??= setInterval(() => void this.tick(), CHECK_MS);
        const id = getPlaylist()?._id ?? '';
        if (id === this.openId) return;
        this.openId = id;
        clearTimeout(this.openTimer);
        this.openTimer = setTimeout(() => void this.tick(), SOURCE_OPEN_DELAY_MS);
    }

    async tick(): Promise<void> {
        const playlist = this.getPlaylist();
        if (!playlist || this.running) return;
        this.running = true;
        try {
            const bridge = window.electron?.yaiAccount;
            const status =
                typeof bridge === 'function'
                    ? await bridge({ cmd: 'status' })
                    : undefined;
            const site = status?.sourceSettings?.[playlist._id];
            if (site) applySiteSettings(playlist._id, site);
            await this.refresh(playlist);
            if (status?.phase === 'signedIn' && status.sourceProfiles?.[playlist._id]) {
                await this.injector.get(SourceReportService).report(playlist);
            }
        } catch (error) {
            console.warn('[source] scheduled check failed', error);
        } finally {
            this.running = false;
        }
    }

    private async refresh(playlist: PlaylistMeta): Promise<void> {
        const id = playlist._id;
        const own = readSourceSchedule(id);
        const playlistMode =
            own.playlist ?? (playlist.autoRefresh ? 'STARTUP' : undefined);
        const playlistDue = isRefreshDue(
            playlistMode,
            own.playlistAt ?? playlist.updateDate,
            this.startedPlaylist.has(id)
        );
        const epgDue = isRefreshDue(
            own.epg,
            own.epgAt,
            this.startedEpg.has(id)
        );
        if (!playlistDue && !epgDue) return;
        if (playlist.macAddress) {
            // The portal answers only for the source its store has open.
            const store = this.injector.get(StalkerStore);
            if (store.currentPlaylist()?._id !== id) return;
        }
        if (playlistDue) {
            this.startedPlaylist.add(id);
            writeSourceSchedule(id, { playlistAt: Date.now() });
        }
        if (epgDue) {
            this.startedEpg.add(id);
            writeSourceSchedule(id, { epgAt: Date.now() });
        }
        if (playlist.macAddress) {
            const stalker = this.injector.get(StalkerSyncService);
            if (playlistDue) {
                await stalker.sync(playlist, epgDue ? 'portal' : 'live');
            } else {
                await stalker.refreshGuide(playlist);
            }
            return;
        }
        if (playlistDue) await runSourceRefresher(playlist);
        if (epgDue) await this.refreshGuide(playlist);
    }

    private async refreshGuide(playlist: PlaylistMeta): Promise<void> {
        const tools = this.injector.get(PlaylistEpgToolsService);
        const bridge = this.injector.get(EpgRuntimeBridgeService);
        const trust = this.injector.get(SettingsStore).getTrustOptions();
        for (const url of tools.epgUrlsOf(playlist)) {
            const result = await bridge.forceFetchEpg(url, trust);
            if (result?.success) markEpgFetched(url);
        }
    }
}
