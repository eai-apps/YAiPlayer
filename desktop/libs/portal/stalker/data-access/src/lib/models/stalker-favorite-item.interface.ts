import type { StalkerGroupedSeason } from '../stalker-season-grouping';
import {
    StalkerVodDetails,
    StalkerVodInfo,
} from '@iptvnator/shared/interfaces';

export type StalkerSeriesFlag = true | 1 | '1';

/**
 * Loose source shape coming from Stalker responses / favorites payloads.
 * Keep optional to model heterogeneous portal responses.
 */
export interface StalkerVodSource {
    id?: string | number;
    stream_id?: string | number;
    movie_id?: string | number;
    series_id?: string | number;
    cmd?: string;
    series?: unknown[];
    has_files?: number;
    /**
     * Temporary-link flags the portal sets on a row. Carried through every
     * normalizer because playback and downloads read them to decide whether
     * `create_link` is required — dropping one fails open.
     */
    use_http_tmp_link?: unknown;
    use_load_balancing?: unknown;
    is_series?: boolean | number | string | null | undefined;
    video_id?: string;
    category_id?: string | number;
    title?: string;
    cover?: string;
    logo?: string;
    screenshot_uri?: string;
    name?: string;
    o_name?: string;
    description?: string;
    actors?: string;
    director?: string;
    releasedate?: string;
    year?: string;
    genre?: string;
    genres_str?: string;
    rating_imdb?: string | number;
    rating_kinopoisk?: string | number;
    info?: Partial<StalkerVodInfo> | null;
    /** Seasons of a show grouped from "[S01]" film rows (desktop). */
    yai_seasons?: StalkerGroupedSeason[];
    yai_base_title?: string;
    yai_original_title?: string;
    /** Today's catalogue row of a show the portal filed under a new id. */
    yai_media_id?: string;
}

/**
 * Normalized VOD item used by Stalker detail/favorites flows.
 */
export interface StalkerSelectedVodItem extends StalkerVodDetails {
    series?: unknown[];
    yai_seasons?: StalkerGroupedSeason[];
    has_files?: number;
    is_series?: true;
    video_id?: string;
    category_id?: string;
    /** See {@link StalkerVodSource.use_http_tmp_link}. */
    use_http_tmp_link?: unknown;
    use_load_balancing?: unknown;
}

/**
 * Favorite item persisted for Stalker portal.
 */
export interface StalkerFavoriteItem {
    id?: string | number;
    stream_id?: string | number;
    movie_id?: string | number;
    series_id?: string | number;
    category_id?: string;
    cmd?: string;
    name?: string;
    o_name?: string;
    logo?: string;
    details?: StalkerSelectedVodItem;
    [key: string]: unknown;
}
