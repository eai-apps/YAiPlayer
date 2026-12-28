import { createEntityAdapter, EntityAdapter, EntityState } from '@ngrx/entity';
import { PlaylistMeta } from '@iptvnator/shared/interfaces';

export const playlistsAdapter: EntityAdapter<PlaylistMeta> =
    createEntityAdapter<PlaylistMeta>({
        selectId: (item: PlaylistMeta) => item._id,
    });

/** YaiPlayer account: the computer shows only the active profile's sources. */
export interface AccountProfileFilter {
    activeProfileId: string;
    /** The main profile, when the active one also sees its sources. */
    sharedProfileId?: string;
    /** Local ids of other profiles' sources chosen for the active one. */
    sharedSources?: string[];
    /** Local source id → owning account profile. Sources not listed are shown everywhere. */
    sourceProfiles: Record<string, string>;
}

export interface PlaylistMetaState extends EntityState<PlaylistMeta> {
    selectedId: string;
    allPlaylistsLoaded: boolean;
    loadFailed: boolean;
    accountFilter?: AccountProfileFilter | null;
}

export function visibleForAccount(
    playlists: PlaylistMeta[],
    filter: AccountProfileFilter | null | undefined
): PlaylistMeta[] {
    if (!filter) return playlists;
    return playlists.filter((playlist) => {
        const owner = filter.sourceProfiles[playlist._id];
        return (
            !owner ||
            owner === filter.activeProfileId ||
            !!filter.sharedSources?.includes(playlist._id) ||
            (!!filter.sharedProfileId && owner === filter.sharedProfileId)
        );
    });
}

export const initialPlaylistMetaState: PlaylistMetaState =
    playlistsAdapter.getInitialState({
        selectedId: '',
        allPlaylistsLoaded: false,
        loadFailed: false,
        accountFilter: null,
    });

export const {
    selectIds,
    selectEntities: getPlaylistMetaEntities,
    selectAll: getAllPlaylistsMeta,
    selectTotal,
} = playlistsAdapter.getSelectors();
