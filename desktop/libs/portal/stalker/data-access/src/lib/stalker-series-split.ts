import {
    fromVodSeriesCategoryId,
    getStalkerNativeSeries,
    isStalkerSeasonRow,
    groupStalkerSeasonRows,
    isStalkerSeriesCategoryTitle,
    isStalkerSeriesLikeRow,
    setStalkerNativeSeries,
    stalkerSeriesBaseTitle,
    toVodSeriesCategoryId,
    type StalkerSeasonRowLike,
} from './stalker-season-grouping';

interface RawCategory {
    id?: unknown;
    title?: unknown;
    censored?: unknown;
}

export interface StalkerSplitCategory {
    category_name: string;
    category_id: string;
    censored: boolean;
}

type CategoryRequest = (type: 'vod' | 'series') => Promise<unknown>;

function categoryRows(response: unknown): RawCategory[] | null {
    const js = (response as { js?: unknown } | null)?.js;
    if (Array.isArray(js)) return js as RawCategory[];
    const data = (js as { data?: unknown } | null)?.data;
    return Array.isArray(data) ? (data as RawCategory[]) : null;
}

function toCategory(row: RawCategory, id: string): StalkerSplitCategory {
    return {
        category_name: String(row.title ?? ''),
        category_id: id,
        censored: row.censored === 1 || row.censored === '1',
    };
}

const pending = new Map<string, Promise<boolean>>();

/**
 * Whether the portal has a series section of its own. A portal without one
 * (series categories fail or come back empty) keeps its shows in the film
 * catalogue; they are then shown in the series section instead.
 */
export async function stalkerHasNativeSeries(
    portalKey: string,
    request: CategoryRequest
): Promise<boolean> {
    const known = getStalkerNativeSeries(portalKey);
    if (known !== undefined) return known;
    let probe = pending.get(portalKey);
    if (!probe) {
        probe = request('series')
            .then((response) => {
                const rows = categoryRows(response) ?? [];
                return rows.some(
                    (row) =>
                        String(row.id ?? '') !== '*' &&
                        String(row.title ?? '')
                            .trim()
                            .toLowerCase() !== 'all'
                );
            })
            .catch(() => false)
            .then((has) => {
                setStalkerNativeSeries(portalKey, has);
                pending.delete(portalKey);
                return has;
            });
        pending.set(portalKey, probe);
    }
    return probe;
}

/**
 * Series categories taken from the film catalogue: the categories whose
 * title says series ("Мировые сериалы"). Their ids are prefixed so the
 * content request asks `type=vod` for them.
 */
export async function loadVodSeriesCategories(
    request: CategoryRequest
): Promise<StalkerSplitCategory[]> {
    const rows = categoryRows(await request('vod')) ?? [];
    return rows
        .filter(
            (row) =>
                String(row.id ?? '') !== '*' &&
                isStalkerSeriesCategoryTitle(row.title)
        )
        .map((row) => toCategory(row, toVodSeriesCategoryId(String(row.id))));
}

/** Film categories without the series ones (portal without series section). */
export function withoutSeriesCategories<
    T extends { category_name: string; category_id: string },
>(categories: readonly T[]): T[] {
    return categories.filter(
        (category) =>
            category.category_id === '*' ||
            !isStalkerSeriesCategoryTitle(category.category_name)
    );
}

/**
 * The rows a catalogue page shows on a portal without a series section:
 * the series section keeps only shows, the film section drops them.
 */
export function splitStalkerCatalogRows<T extends StalkerSeasonRowLike>(
    contentType: string,
    rows: readonly T[],
    portalKey: string,
    category: unknown = ''
): T[] {
    // Series section showing a film category: only the shows.
    if (
        contentType === 'series' &&
        (fromVodSeriesCategoryId(category) !== null ||
            (String(category) === '*' &&
                getStalkerNativeSeries(portalKey) === false))
    )
        return rows.filter(isStalkerSeriesLikeRow);
    // Films of a portal without a series section: the "[S01]" season rows
    // are shown under Series instead. Other series-like rows stay (some
    // portals keep shows with their own episode list among the films).
    if (contentType === 'vod' && getStalkerNativeSeries(portalKey) === false)
        return rows.filter((row) => !isStalkerSeasonRow(row));
    return [...rows];
}

/** Season rows of one show become one card (both sections). */
export function groupStalkerCatalogRows<T extends StalkerSeasonRowLike>(
    contentType: string,
    rows: readonly T[]
): T[] {
    if (contentType !== 'vod' && contentType !== 'series') return [...rows];
    return groupStalkerSeasonRows(rows).map((row) =>
        contentType === 'series' || isStalkerSeriesLikeRow(row)
            ? withoutTitleTags(row)
            : row
    );
}

/** A show's title without "[02 из 08]", "[ua]", "[ru]"; films keep theirs. */
function withoutTitleTags<T extends StalkerSeasonRowLike>(row: T): T {
    const clean = (value: unknown) =>
        typeof value === 'string' && value.includes('[')
            ? stalkerSeriesBaseTitle(value) || value
            : value;
    const name = clean(row.name);
    const original = clean(row.o_name);
    return name === row.name && original === row.o_name
        ? row
        : { ...row, name, o_name: original };
}
