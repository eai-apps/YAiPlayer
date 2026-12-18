import { Injectable, Injector, inject } from '@angular/core';
import { MatSnackBar } from '@angular/material/snack-bar';
import { Store } from '@ngrx/store';
import { TranslateService } from '@ngx-translate/core';
import { PlaylistActions } from '@iptvnator/m3u-state';
import { resolvePlaylistEpgSourceState } from '@iptvnator/shared/m3u-utils';
import { EpgRuntimeBridgeService } from '@iptvnator/epg/data-access';
import { SettingsStore } from '@iptvnator/services';
import { NotificationService } from '@iptvnator/services/notifications';
import type { PlaylistMeta } from '@iptvnator/shared/interfaces';
import { PlaylistRefreshActionService } from './playlist-refresh-action.service';

/** The app's own extra guides (the Android player's «дополнительные источники» 1 and 2). */
export const RESERVE_EPG_URLS: readonly string[] = [
    'https://epgx.net/epg.xml.gz',
    'http://ru.epg.one/epg.xml.gz',
];

/** How long the provider's own guide gets before extra guides are offered. */
export const RESERVE_OFFER_DELAY_MS = 150_000;

export type EpgRefreshTarget = 'playlist' | 'reserve1' | 'reserve2' | 'all';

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
        return Boolean(playlist && this.epgBridge.supportsDataManagement);
    }

    /** M3U keeps extra guides on the playlist; Xtream/Stalker use the global guide list. */
    private isPortal(playlist: PlaylistMeta | null | undefined): boolean {
        return Boolean(playlist && (playlist.serverUrl || playlist.macAddress));
    }

    /** Wiping the stored guide is global, so every playlist type may do it. */
    canClearEpg(playlist: PlaylistMeta | null | undefined): boolean {
        return Boolean(playlist && this.epgBridge.supportsDataManagement);
    }

    epgUrlsOf(playlist: PlaylistMeta | null | undefined): string[] {
        const source = this.isPortal(playlist)
            ? (this.settingsStore.epgUrl?.() ?? [])
            : (playlist?.epgUrls ?? []);
        return source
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

    /** Extra guides are kept as the playlist's own manual sources. */
    hasReserve(playlist: PlaylistMeta | null | undefined): boolean {
        const urls = this.epgUrlsOf(playlist);
        return RESERVE_EPG_URLS.some((url) => urls.includes(url));
    }

    private setReserve(playlist: PlaylistMeta, urls: readonly string[], on: boolean): PlaylistMeta {
        const reserve = new Set(RESERVE_EPG_URLS);
        if (this.isPortal(playlist)) {
            const current = (this.settingsStore.epgUrl?.() ?? []).filter(
                (u: string) => !reserve.has(u)
            );
            void this.settingsStore.updateSettings({
                epgUrl: on ? [...current, ...urls] : current,
            });
            return playlist;
        }
        const manual = (playlist.manualEpgUrls ?? []).filter((u) => !reserve.has(u));
        const wanted = on ? [...manual, ...urls] : manual;
        const state = resolvePlaylistEpgSourceState({
            autoImportEpg: playlist.autoImportEpg,
            detectedEpgUrls: playlist.detectedEpgUrls,
            enabledEpgUrls: (playlist.epgUrls ?? []).filter((u) => !reserve.has(u)),
            manualEpgUrls: wanted,
            disabledEpgUrls: playlist.disabledEpgUrls,
        });
        const meta = {
            _id: playlist._id,
            epgUrls: state.epgUrls,
            detectedEpgUrls: state.detectedEpgUrls,
            manualEpgUrls: state.manualEpgUrls,
            disabledEpgUrls: state.disabledEpgUrls,
        } as PlaylistMeta;
        this.injector
            .get(Store)
            .dispatch(PlaylistActions.updatePlaylistMeta({ playlist: meta }));
        return { ...playlist, ...meta };
    }

    /**
     * Downloads one guide: the playlist's own, an extra one, or all. An extra
     * source is attached to the playlist first, so it also feeds later lookups.
     */
    async refreshEpgFrom(
        playlist: PlaylistMeta | null | undefined,
        target: EpgRefreshTarget
    ): Promise<void> {
        if (!playlist || !this.canManageEpg(playlist)) return;
        if (this.isPortal(playlist) && target === 'playlist') {
            // A portal's own guide comes from the portal itself.
            this.refreshPlaylist(playlist);
            return;
        }
        const reserveUrls =
            target === 'reserve1'
                ? [RESERVE_EPG_URLS[0]]
                : target === 'reserve2'
                  ? [RESERVE_EPG_URLS[1]]
                  : target === 'all'
                    ? [...RESERVE_EPG_URLS]
                    : [];
        let current = playlist;
        if (reserveUrls.length > 0) {
            const own = this.epgUrlsOf(playlist).filter(
                (u) => !RESERVE_EPG_URLS.includes(u)
            );
            const keep = this.epgUrlsOf(playlist).filter((u) =>
                RESERVE_EPG_URLS.includes(u)
            );
            current = this.setReserve(
                playlist,
                Array.from(new Set([...keep, ...reserveUrls])),
                true
            );
            void own;
        }
        const urls =
            target === 'playlist'
                ? this.epgUrlsOf(playlist).filter(
                      (u) => !RESERVE_EPG_URLS.includes(u)
                  )
                : target === 'all' && !this.isPortal(playlist)
                  ? this.epgUrlsOf(current)
                  : reserveUrls;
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

    /** «Запасная телепрограмма»: switches the extra guides on or off for the playlist. */
    setReserveEnabled(playlist: PlaylistMeta | null | undefined, on: boolean): void {
        if (!playlist || !this.canManageEpg(playlist)) return;
        this.setReserve(playlist, RESERVE_EPG_URLS, on);
    }

    private readonly firstSeenAt = new Map<string, number>();
    private readonly offered = new Set<string>();

    /**
     * Offers the extra guides once per playlist, and only after the provider's
     * own guide has had time to load: the check runs `RESERVE_OFFER_DELAY_MS`
     * after the playlist was first seen and only if the channel still has no
     * programme. `hasPrograms` is re-read when the timer fires.
     */
    offerReserveGuide(
        playlist: PlaylistMeta | null | undefined,
        hasPrograms: () => boolean
    ): () => void {
        if (
            !playlist ||
            !this.canManageEpg(playlist) ||
            this.offered.has(playlist._id) ||
            this.hasReserve(playlist)
        ) {
            return () => undefined;
        }
        const first = this.firstSeenAt.get(playlist._id) ?? Date.now();
        this.firstSeenAt.set(playlist._id, first);
        const wait = Math.max(1000, first + RESERVE_OFFER_DELAY_MS - Date.now());
        const timer = setTimeout(() => {
            if (hasPrograms() || this.offered.has(playlist._id)) return;
            this.offered.add(playlist._id);
            const translate = this.injector.get(TranslateService);
            this.injector
                .get(MatSnackBar)
                .open(
                    translate.instant('SYNC.RESERVE_OFFER'),
                    translate.instant('SYNC.RESERVE_ACTION'),
                    { duration: 30_000 }
                )
                .onAction()
                .subscribe(() => {
                    void this.refreshEpgFrom(playlist, 'all');
                });
        }, wait);
        return () => clearTimeout(timer);
    }
}
