import { inject, Injectable } from '@angular/core';
import { Store } from '@ngrx/store';
import {
    PlaylistActions,
    selectAllPlaylistsMeta,
    selectPlaylistsLoadingFlag,
} from '@iptvnator/m3u-state';
import {
    DatabaseService,
    PlaylistsService,
    SettingsStore,
} from '@iptvnator/services';
import { Playlist } from '@iptvnator/shared/interfaces';
import { filter, firstValueFrom, Observable, take } from 'rxjs';
import { applyKitShare, KitTargets } from './kit-share';
import { buildKitState, KitSources } from './kit-state';
import { KitItem, KitState } from './kit-types';

/** Kit reads and writes through the same services as the classic screens. */
@Injectable({ providedIn: 'root' })
export class KitDataService {
    private readonly store = inject(Store);
    private readonly playlists = inject(PlaylistsService);
    private readonly database = inject(DatabaseService);
    private readonly settings = inject(SettingsStore);
    /** Writes go one after another, as they were made. */
    private queue: Promise<unknown> = Promise.resolve();
    private changed = false;

    /** The sources this profile sees, once the app has read them. */
    private async visible(): Promise<Playlist[]> {
        await firstValueFrom(
            this.store
                .select(selectPlaylistsLoadingFlag)
                .pipe(filter(Boolean), take(1))
        );
        return (await firstValueFrom(
            this.store.select(selectAllPlaylistsMeta)
        )) as Playlist[];
    }

    async state(): Promise<KitState> {
        await this.queue;
        return buildKitState(
            await this.visible(),
            this.settings.language?.() ?? 'en',
            this.sources()
        );
    }

    async fileText(id: string): Promise<string> {
        if (!(await this.visible()).some((one) => one._id === id)) return '';
        return firstValueFrom(this.playlists.getRawPlaylistById(id));
    }

    share(
        id: string,
        list: 'favorites' | 'recents',
        added: KitItem[],
        removed: KitItem[]
    ): Promise<unknown> {
        this.queue = this.queue
            .then(async () => {
                const playlist = (await this.visible()).find(
                    (one) => one._id === id
                );
                if (!playlist) return;
                this.changed = true;
                await applyKitShare(
                    this.targets(),
                    playlist,
                    list,
                    added,
                    removed
                );
            })
            .catch(() => {
                // The entry carries stream addresses: nothing about it is logged.
                console.warn('[kit] a change could not be saved');
            });
        return this.queue;
    }

    /** Leaving Kit: the classic screens read the sources again. */
    async leave(): Promise<void> {
        await this.queue;
        if (!this.changed) return;
        this.changed = false;
        this.store.dispatch(PlaylistActions.loadPlaylists());
    }

    private sources(): KitSources {
        return {
            favorites: async (meta) =>
                meta.macAddress
                    ? firstValueFrom(
                          this.playlists.getPortalFavorites(meta._id)
                      )
                    : (meta.favorites ?? []),
            recents: (meta) =>
                firstValueFrom(
                    this.playlists.getPlaylistRecentlyViewed(meta._id)
                ),
            full: async (id) =>
                (await firstValueFrom(this.playlists.getPlaylistById(id))) ??
                null,
            xtreamFavorites: (id) => this.database.getFavorites(id),
            xtreamRecents: (id) => this.database.getRecentItems(id),
        };
    }

    private targets(): KitTargets {
        const done = <T>(work: Observable<T>) =>
            firstValueFrom(work, { defaultValue: null });
        return {
            m3uFavorite: (id, add, url) =>
                done(
                    this.playlists.mutateM3uFavorites(id, {
                        kind: add ? 'add' : 'remove',
                        url,
                        channelId: url,
                    })
                ),
            m3uRecent: (id, item) =>
                done(this.playlists.addM3uRecentlyViewed(id, item)),
            portalFavorite: (id, item) =>
                done(
                    this.playlists.addPortalFavorite(
                        id,
                        item as unknown as Parameters<
                            PlaylistsService['addPortalFavorite']
                        >[1]
                    )
                ),
            portalUnfavorite: (id, itemId) =>
                done(this.playlists.removeFromPortalFavorites(id, itemId)),
            portalRecent: (id, item) =>
                done(this.playlists.addPortalRecentlyViewed(id, item)),
            forgetRecent: (id, identity) =>
                done(
                    this.playlists.removeFromPlaylistRecentlyViewed(
                        id,
                        identity
                    )
                ),
            contentId: async (id, xtreamId, type) =>
                (await this.database.getContentByXtreamId(xtreamId, id, type))
                    ?.id ?? null,
            catalogFavorite: (id, content, add) =>
                add
                    ? this.database.addToFavorites(content, id)
                    : this.database.removeFromFavorites(content, id),
            catalogRecent: (id, content, add) =>
                add
                    ? this.database.addRecentItem(content, id)
                    : this.database.removeRecentItem(content, id),
        };
    }
}
