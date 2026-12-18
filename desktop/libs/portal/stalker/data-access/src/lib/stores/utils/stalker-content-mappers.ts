import { getStalkerLiveRowGenre } from '@iptvnator/shared/interfaces';
import { isStalkerItemWithheld } from './stalker-parental-lock.utils';
import {
    firstNonBlankStalkerId,
    normalizeStalkerEntityId,
} from '../../stalker-vod.utils';
import {
    StalkerContentItem,
    StalkerItvChannel,
    StalkerVodSource,
} from '../../models';

import { makeAbsoluteUrl } from '../../stalker-artwork.utils';
export { makeAbsoluteUrl } from '../../stalker-artwork.utils';

/**
 * Post-process stalker items to convert relative URLs to absolute
 */
export function processItemUrls<T extends StalkerVodSource>(
    item: T,
    portalUrl: string
): T {
    const processed = { ...item };

    // Convert screenshot_uri to absolute URL
    if (processed.screenshot_uri) {
        processed.screenshot_uri = makeAbsoluteUrl(
            portalUrl,
            processed.screenshot_uri
        );
    }

    return processed;
}

/**
 * Some portals put markup into titles (`Amedia 1 <span style=color:lime>HD</span>`).
 * Show the text only, never the tags.
 */
export function cleanStalkerTitle<T>(value: T): T {
    if (typeof value !== 'string' || !value.includes('<')) return value;
    const text = value
        .replace(/<[^>]*>/g, ' ')
        .replace(/<[^>]*$/g, ' ')
        .replace(/&nbsp;/gi, ' ')
        .replace(/&amp;/gi, '&')
        .replace(/&lt;/gi, '<')
        .replace(/&gt;/gi, '>')
        .replace(/&quot;/gi, '"')
        .replace(/&#39;/g, "'")
        .replace(/\s+/g, ' ')
        .trim();
    return (text || value) as T;
}

export function toStalkerContentItem(
    item: StalkerVodSource,
    portalUrl: string
): StalkerContentItem {
    const processed = processItemUrls(item, portalUrl);
    const named = processed as StalkerVodSource & {
        name?: unknown;
        o_name?: unknown;
    };
    return {
        ...processed,
        ...(typeof named.name === 'string'
            ? { name: cleanStalkerTitle(named.name) }
            : {}),
        ...(typeof named.o_name === 'string'
            ? { o_name: cleanStalkerTitle(named.o_name) }
            : {}),
        cover: processed.screenshot_uri,
    };
}

/**
 * Local category filter for fully cached ITV channel lists.
 * Mirrors the portal-side `genre=<id>` filter of `get_ordered_list`.
 */
export function filterItvChannelsByGenre(
    channels: StalkerItvChannel[],
    categoryId: string | null | undefined
): StalkerItvChannel[] {
    if (!categoryId || categoryId === '*') {
        return channels;
    }

    return channels.filter(
        (channel) => getStalkerLiveRowGenre(channel) === categoryId
    );
}

/** Either provider ID can identify a saved channel. A collision across rows is ambiguous. */
export function findStalkerHandoffChannel(
    channels: readonly StalkerItvChannel[],
    id: string,
    lockedGenres: ReadonlySet<string>
): StalkerItvChannel | null {
    const matches = channels.filter(
        (row) =>
            normalizeStalkerEntityId(row.id) === id ||
            normalizeStalkerEntityId(row.stream_id) === id
    );
    return matches.length === 1 &&
        !isStalkerItemWithheld(matches[0], 'itv', lockedGenres)
        ? matches[0]
        : null;
}

export function toStalkerItvChannel(
    item: StalkerContentItem
): StalkerItvChannel {
    return {
        ...item,
        // First NON-BLANK id: a blank `id` beside a valid `stream_id` must
        // not shadow it, or the row is unselectable and unplayable.
        id: firstNonBlankStalkerId(item.id, item.stream_id) ?? '',
        cmd: String(item.cmd ?? ''),
        name:
            typeof item.name === 'string'
                ? cleanStalkerTitle(item.name)
                : undefined,
        o_name:
            typeof item.o_name === 'string'
                ? cleanStalkerTitle(item.o_name)
                : undefined,
        logo: typeof item.logo === 'string' ? item.logo : undefined,
    };
}
