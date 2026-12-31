import { Injectable, inject } from '@angular/core';
import { MatSnackBar } from '@angular/material/snack-bar';
import { Store } from '@ngrx/store';
import { TranslateService } from '@ngx-translate/core';
import { PlaylistActions } from '@iptvnator/m3u-state';
import {
    StalkerDayEpgService,
    StalkerSessionService,
} from '@iptvnator/portal/stalker/data-access';
import { StalkerStore } from '@iptvnator/portal/stalker/data-access/store';
import type { PlaylistMeta } from '@iptvnator/shared/interfaces';

export type StalkerSyncTarget = 'portal' | 'live' | 'library';

/** When the portal's guide was last read by hand or by the daily refresh. */
export const portalGuideDateKey = (playlistId: string): string =>
    `yai-portal-guide-date:${playlistId}`;

/** Channels that had a guide at that time. */
export const portalGuideChannelsKey = (playlistId: string): string =>
    `yai-portal-guide-channels:${playlistId}`;

/**
 * YAiPlayer desktop: «Обновить Stalker-портал» and the portal's own guide,
 * with a visible start and result.
 */
@Injectable({ providedIn: 'root' })
export class StalkerSyncService {
    private readonly store = inject(StalkerStore);
    private readonly session = inject(StalkerSessionService);
    private readonly appStore = inject(Store);
    private readonly dayEpg = inject(StalkerDayEpgService);
    private readonly snackBar = inject(MatSnackBar);
    private readonly translate = inject(TranslateService);
    private running = false;

    async sync(playlist: PlaylistMeta, what: StalkerSyncTarget): Promise<void> {
        if (
            this.running ||
            this.store.currentPlaylist()?._id !== playlist._id
        ) {
            return;
        }
        this.running = true;
        this.say('SYNC.STALKER_UPDATING', 0);
        try {
            if (what === 'portal') {
                this.session.clearCachedToken(playlist._id);
            }
            // A channel failure must not keep films and series from updating.
            const channelsFailed =
                what !== 'library' &&
                !(await this.store.refreshItvChannels().catch(() => false));
            if (channelsFailed && what === 'live') {
                this.say('SYNC.STALKER_FAILED');
                return;
            }
            const previous = this.store.selectedContentType();
            if (what === 'live') this.store.setSelectedContentType('itv');
            if (what === 'library') this.store.setSelectedContentType('vod');
            this.store.resetCategories();
            this.store.reloadCategories();
            if (previous !== this.store.selectedContentType()) {
                this.store.setSelectedContentType(previous);
            }
            if (what === 'portal') {
                this.saveGuideDate(playlist, await this.loadGuide());
            }
            this.appStore.dispatch(
                PlaylistActions.updatePlaylistMeta({
                    playlist: {
                        _id: playlist._id,
                        updateDate: Date.now(),
                    } as PlaylistMeta,
                })
            );
            this.say(
                channelsFailed ? 'SYNC.STALKER_FAILED' : 'SYNC.STALKER_DONE'
            );
        } catch (error) {
            console.warn('[stalker] manual refresh failed', error);
            this.say('SYNC.STALKER_FAILED');
        } finally {
            this.running = false;
        }
    }

    /** Drops the cached portal guide and reads it from the portal again. */
    async refreshGuide(playlist: PlaylistMeta): Promise<void> {
        if (
            this.running ||
            this.store.currentPlaylist()?._id !== playlist._id
        ) {
            return;
        }
        this.running = true;
        this.say('SYNC.EPG_PROVIDER_LOADING', 0);
        try {
            const channels = await this.loadGuide();
            this.saveGuideDate(playlist, channels);
            this.say(
                channels > 0
                    ? 'SYNC.EPG_PROVIDER_DONE'
                    : 'SYNC.EPG_PROVIDER_EMPTY'
            );
        } finally {
            this.running = false;
        }
    }

    private saveGuideDate(playlist: PlaylistMeta, channels: number): void {
        if (channels > 0) {
            localStorage.setItem(
                portalGuideDateKey(playlist._id),
                String(Date.now())
            );
            localStorage.setItem(
                portalGuideChannelsKey(playlist._id),
                String(channels)
            );
        }
    }

    private async loadGuide(): Promise<number> {
        this.store.clearBulkItvEpgCache();
        this.dayEpg.clear();
        await this.store.ensureBulkItvEpg(168);
        // The channel screen may have started the same download first.
        for (let i = 0; i < 120 && this.store.isLoadingBulkItvEpg(); i++) {
            await new Promise((resolve) => setTimeout(resolve, 500));
        }
        return Object.keys(this.store.bulkItvEpgByChannel()).length;
    }

    private say(key: string, duration = 5_000): void {
        this.snackBar.open(this.translate.instant(key), undefined, {
            duration: duration || undefined,
        });
    }
}
