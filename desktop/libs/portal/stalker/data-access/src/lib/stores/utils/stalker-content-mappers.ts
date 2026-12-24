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
const LOGO_FIELDS = ['logo_url', 'icon', 'icon_url', 'logo_big', 'img', 'image'];

function firstLogoField(item: Record<string, unknown>): string | undefined {
    for (const key of LOGO_FIELDS) {
        const value = item[key];
        if (typeof value === 'string' && value.trim()) return value;
    }
    return undefined;
}

/**
 * Address of a channel logo. A full address stays; "/x.png" is taken from the
 * portal host; "dir/x.png" from the portal root; a bare "x.png" lives in the
 * portal's `misc/logos/320` folder (same rules as the Android player).
 */
export function absoluteStalkerLogo(portalUrl: string, logo: string): string {
    const raw = logo.trim();
    if (!raw) return '';
    if (/^https?:\/\//i.test(raw)) return raw;
    try {
        const url = new URL(portalUrl);
        if (raw.startsWith('//')) return `${url.protocol}${raw}`;
        if (raw.startsWith('/')) return `${url.origin}${raw}`;
        const root =
            url.origin +
            url.pathname
                .replace(/\/(?:server\/load\.php|portal\.php|[^/]*\.php)$/i, '')
                .replace(/\/c\/?$/i, '')
                .replace(/\/+$/, '');
        return raw.includes('/')
            ? `${root}/${raw}`
            : `${root}/misc/logos/320/${raw}`;
    } catch {
        return raw;
    }
}

export function processItemUrls<T extends StalkerVodSource>(
    item: T,
    portalUrl: string
): T {
    const processed = { ...item };

    // A channel logo is usually a bare file name ("212.png") that lives in
    // the portal's logo folder; the Android player expands it the same way.
    const withLogo = processed as T & { logo?: unknown };
    const logoSource =
        typeof withLogo.logo === 'string' && withLogo.logo.trim()
            ? withLogo.logo
            : firstLogoField(item as unknown as Record<string, unknown>);
    if (logoSource) {
        withLogo.logo = absoluteStalkerLogo(portalUrl, logoSource);
    }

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
const BB_TAG = /\[\/?(?:b|br|i|u|s|center|font[^\]]*|color[^\]]*|size[^\]]*)\]/gi;

export function cleanStalkerTitle<T>(value: T): T {
    if (typeof value === 'string' && BB_TAG.test(value)) {
        BB_TAG.lastIndex = 0;
        const stripped = value.replace(BB_TAG, ' ').replace(/\s+/g, ' ').trim();
        return cleanStalkerTitle((stripped || value) as T);
    }
    if (typeof value === 'string' && value.includes('&#') && !value.includes('<')) {
        return decodeNumericEntities(value) as T;
    }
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
        .replace(/&#(x?[0-9a-f]+);/gi, (match, code: string) =>
            numericEntity(match, code)
        )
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
    const name =
        typeof named.name === 'string' ? cleanStalkerTitle(named.name) : '';
    const original =
        typeof named.o_name === 'string' ? cleanStalkerTitle(named.o_name) : '';
    // `name` is the portal's title in the language we ask for (stb_lang),
    // `o_name` the original one. Most views read `o_name` first, which put
    // English originals on the screen; show the localized title everywhere
    // and keep the original aside.
    return {
        ...processed,
        ...(typeof named.name === 'string' ? { name } : {}),
        ...(name
            ? { o_name: name, ...(original ? { yai_original_title: original } : {}) }
            : typeof named.o_name === 'string'
              ? { o_name: original }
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

function numericEntity(match: string, code: string): string {
    const value = code.toLowerCase().startsWith('x')
        ? parseInt(code.slice(1), 16)
        : parseInt(code, 10);
    return Number.isFinite(value) && value > 0 && value < 0x110000
        ? String.fromCodePoint(value)
        : match;
}

/** "&#1055;&#1077;" → "Пе": some portals send names as numeric entities. */
function decodeNumericEntities(value: string): string {
    return value.replace(/&#(x?[0-9a-f]+);/gi, (match, code: string) =>
        numericEntity(match, code)
    );
}
