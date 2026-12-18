import { Injectable, Injector, inject } from '@angular/core';
import { EpgRuntimeBridgeService } from '@iptvnator/epg/data-access';
import { SettingsStore } from '@iptvnator/services';
import { NotificationService } from '@iptvnator/services/notifications';
import type { PlaylistMeta } from '@iptvnator/shared/interfaces';
import { PlaylistRefreshActionService } from './playlist-refresh-action.service';

/**
 * YAiPlayer desktop: the rail's refresh menu. Refreshes the open playlist,
 * its programme guide, or both from scratch, and wipes the stored guide.
 */
@Injectable({ providedIn: 'root' })
export class PlaylistEpgToolsService {
    private readonly epgBridge = inject(EpgRuntimeBridgeService);
    private readonly settingsStore = inject(SettingsStore);
    private readonly notifications = inject(NotificationService);
    private readonly injector = inject(Injector);

    /** Resolved on use: the refresh action pulls in the whole store. */
    private get playlistRefresh(): PlaylistRefreshActionService {
        return this.injector.get(PlaylistRefreshActionService);
    }

    canRefreshPlaylist(playlist: PlaylistMeta | null | undefined): boolean {
        return Boolean(playlist && this.playlistRefresh.canRefresh(playlist));
    }

    canManageEpg(playlist: PlaylistMeta | null | undefined): boolean {
        return Boolean(
            playlist &&
                this.epgBridge.supportsDataManagement &&
                !playlist.serverUrl &&
                !playlist.macAddress
        );
    }

    /** Wiping the stored guide is global, so every playlist type may do it. */
    canClearEpg(playlist: PlaylistMeta | null | undefined): boolean {
        return Boolean(playlist && this.epgBridge.supportsDataManagement);
    }

    epgUrlsOf(playlist: PlaylistMeta | null | undefined): string[] {
        return (playlist?.epgUrls ?? [])
            .map((url) => url.trim())
            .filter((url) => url.length > 0);
    }

    refreshPlaylist(playlist: PlaylistMeta | null | undefined): void {
        if (!playlist || !this.canRefreshPlaylist(playlist)) return;
        this.playlistRefresh.refresh(playlist);
    }

    /** Downloads the open playlist's guide again, source by source. */
    async refreshEpg(playlist: PlaylistMeta | null | undefined): Promise<void> {
        if (!playlist || !this.canManageEpg(playlist)) return;
        const urls = this.epgUrlsOf(playlist);
        if (urls.length === 0) {
            this.notifications.error('EPG.NO_SOURCES');
            return;
        }
        let ok = true;
        for (const url of urls) {
            const result = await this.epgBridge.forceFetchEpg(
                url,
                this.settingsStore.getTrustOptions()
            );
            if (result && !result.cancelled && !result.success) ok = false;
        }
        if (ok) this.notifications.success('EPG.FETCH_SUCCESS');
        else this.notifications.error('EPG.ERROR');
    }

    /**
     * Playlist and guide from scratch: the stored guide of its sources goes
     * first, so a source the provider replaced inside the playlist leaves no
     * old data behind; the refresh then reads the playlist again and loads
     * the guide named in it.
     */
    async reloadAll(playlist: PlaylistMeta | null | undefined): Promise<void> {
        if (!playlist) return;
        if (this.canClearEpg(playlist)) {
            await this.epgBridge.clearEpgData();
        }
        if (this.canManageEpg(playlist)) {
            for (const url of this.epgUrlsOf(playlist)) {
                await this.epgBridge.clearEpgDataForSource(url);
            }
        }
        this.refreshPlaylist(playlist);
    }

    /** Removes every stored programme; the next refresh downloads it again. */
    async clearEpg(): Promise<void> {
        if (!this.epgBridge.supportsDataManagement) return;
        const result = await this.epgBridge.clearEpgData();
        if (result?.success === false) this.notifications.error('EPG.ERROR');
        else this.notifications.success('EPG.CLEARED');
    }
}
