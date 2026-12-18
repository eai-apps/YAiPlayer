/**
 * Portals without a series section of their own (an operator panel) file
 * every SEASON of a show as a separate film-catalogue row, "Title [S02]",
 * often with extra tags ("[05 из 06]", "[ua] [ru]"). Each row carries its
 * own nested `series` array (episode numbers) and a season `cmd`; an episode
 * is played with `create_link&cmd=<season cmd>&series=<n>`.
 *
 * The Android player groups those rows into one show with seasons; this is
 * the same grouping for the desktop catalogue.
 */

export interface StalkerGroupedSeason {
    id: string;
    cmd: string;
    seasonNumber: number;
    name: string;
    series: number[];
}

export interface StalkerSeasonRowLike {
    id?: unknown;
    name?: unknown;
    o_name?: unknown;
    cmd?: unknown;
    series?: unknown;
    is_series?: unknown;
    category_id?: unknown;
    yai_seasons?: StalkerGroupedSeason[];
    yai_base_title?: string;
}

const SEASON_TAG = /\[\s*S(\d{1,3})(?:\s*E\d{1,4})?\s*\]/i;
const SEASON_WORD =
    /(?:^|[\s([-])(?:сезон|season|сезони?)\s*(\d{1,3})(?=$|[\s)\].,-])|(?:^|[\s([-])(\d{1,3})\s*(?:-?й\s*)?сезон(?=$|[\s)\].,-])/i;

/** The season a row's title names: "[S02]" → 2, "Сезон 3" → 3. */
export function stalkerSeasonFromTitle(title: unknown): number | null {
    if (typeof title !== 'string' || !title) return null;
    const tag = SEASON_TAG.exec(title);
    if (tag) return Number(tag[1]);
    const word = SEASON_WORD.exec(title);
    if (word) return Number(word[1] ?? word[2]);
    return null;
}

/** True when the title carries a season tag like "[S01]". */
export function hasStalkerSeasonTag(title: unknown): boolean {
    return typeof title === 'string' && SEASON_TAG.test(title);
}

/**
 * The show's own name without season and service tags:
 * "Баба-яга / Яга [S01] [04 из 08] [ua] [ru]" → "Баба-яга / Яга".
 */
export function stalkerSeriesBaseTitle(title: unknown): string {
    if (typeof title !== 'string') return '';
    return title
        .replace(/\[[^\]]*\]/g, ' ')
        .replace(/\(\s*(?:\d{1,3}\s*(?:-?й\s*)?сезон|сезон\s*\d{1,3}|season\s*\d{1,3})\s*\)/gi, ' ')
        .replace(/\s+[-–—:]\s*(?:\d{1,3}\s*(?:-?й\s*)?сезон|сезон\s*\d{1,3}|season\s*\d{1,3})\s*$/i, ' ')
        .replace(/\s+/g, ' ')
        .replace(/[\s:,.\-–—]+$/g, '')
        .trim();
}

function titleOf(row: StalkerSeasonRowLike): string {
    const name = typeof row.name === 'string' ? row.name : '';
    const original = typeof row.o_name === 'string' ? row.o_name : '';
    return hasStalkerSeasonTag(name) || !original ? name : original;
}

function seriesNumbers(value: unknown): number[] {
    if (!Array.isArray(value)) return [];
    return value
        .map((entry) => Number(entry))
        .filter((entry) => Number.isFinite(entry) && entry > 0);
}

/** A row that is one season of a show (tag + its own episode list or flag). */
export function isStalkerSeasonRow(row: StalkerSeasonRowLike): boolean {
    const title = titleOf(row);
    if (!hasStalkerSeasonTag(title) && !hasStalkerSeasonTag(row.o_name)) {
        return false;
    }
    return true;
}

/** Any row that is a series: a season row, a nested episode list or the flag. */
export function isStalkerSeriesLikeRow(row: StalkerSeasonRowLike): boolean {
    if (isStalkerSeasonRow(row)) return true;
    if (seriesNumbers(row.series).length > 0) return true;
    const flag = String(row.is_series ?? '')
        .trim()
        .toLowerCase();
    return flag === '1' || flag === 'true';
}

function seasonOfRow(row: StalkerSeasonRowLike): StalkerGroupedSeason | null {
    const number =
        stalkerSeasonFromTitle(row.name) ?? stalkerSeasonFromTitle(row.o_name);
    if (number === null) return null;
    return {
        id: String(row.id ?? ''),
        cmd: typeof row.cmd === 'string' ? row.cmd : '',
        seasonNumber: number,
        name: typeof row.name === 'string' ? row.name : '',
        series: seriesNumbers(row.series),
    };
}

function groupKey(row: StalkerSeasonRowLike): string {
    const base =
        row.yai_base_title ??
        stalkerSeriesBaseTitle(
            typeof row.name === 'string' && row.name ? row.name : row.o_name
        );
    return `${String(row.category_id ?? '')}\u0000${base.toLowerCase()}`;
}

function mergeSeasons(
    into: StalkerGroupedSeason[],
    extra: readonly StalkerGroupedSeason[]
): StalkerGroupedSeason[] {
    const byNumber = new Map<number, StalkerGroupedSeason>();
    for (const season of [...into, ...extra]) {
        const existing = byNumber.get(season.seasonNumber);
        // Several rows for one season (one per episode on some panels):
        // their episode lists are joined.
        if (existing) {
            const series = Array.from(
                new Set([...existing.series, ...season.series])
            ).sort((a, b) => a - b);
            byNumber.set(season.seasonNumber, { ...existing, series });
        } else {
            byNumber.set(season.seasonNumber, season);
        }
    }
    return Array.from(byNumber.values()).sort(
        (a, b) => a.seasonNumber - b.seasonNumber
    );
}

/**
 * Collapses season rows of one show into a single card. The first row seen
 * stays (with its poster and id), its titles become the show's name and the
 * seasons of every row are attached as `yai_seasons`. Rows that are not
 * season rows pass through untouched. Idempotent: an already grouped card
 * keeps its seasons and absorbs new rows.
 */
export function groupStalkerSeasonRows<T extends StalkerSeasonRowLike>(
    rows: readonly T[]
): T[] {
    const out: T[] = [];
    const groups = new Map<string, number>();
    for (const row of rows) {
        const own = row.yai_seasons
            ? row.yai_seasons
            : (() => {
                  if (!isStalkerSeasonRow(row)) return null;
                  const season = seasonOfRow(row);
                  return season ? [season] : null;
              })();
        if (!own) {
            out.push(row);
            continue;
        }
        const key = groupKey(row);
        const at = groups.get(key);
        if (at === undefined) {
            const base =
                row.yai_base_title ??
                stalkerSeriesBaseTitle(
                    typeof row.name === 'string' && row.name
                        ? row.name
                        : row.o_name
                );
            const sorted = mergeSeasons([], own);
            groups.set(key, out.length);
            out.push({
                ...row,
                name: base || row.name,
                o_name: base || row.o_name,
                yai_base_title: base,
                yai_seasons: sorted,
            });
            continue;
        }
        const current = out[at];
        out[at] = {
            ...current,
            yai_seasons: mergeSeasons(current.yai_seasons ?? [], own),
        };
    }
    return out;
}

/** Every provider id a grouped card stands for (its own and its seasons'). */
export function stalkerGroupedRowIds(row: StalkerSeasonRowLike): string[] {
    const ids = [String(row.id ?? '')];
    for (const season of row.yai_seasons ?? []) ids.push(season.id);
    return ids.filter(Boolean);
}

/**
 * Rows of a title search that are seasons of the same show as `title`.
 * Used to find the seasons that sit on other catalogue pages.
 */
const SUBTITLE_STARTS = [':', ' -', ' –', ' —', '. '];
const MIN_BASE = 3;

function leftPart(key: string): string {
    return key.split('/')[0].trim();
}

function looseKeys(a: string, b: string): boolean {
    if (a === b) return true;
    const [short, long] = a.length <= b.length ? [a, b] : [b, a];
    if (short.length < MIN_BASE || !long.startsWith(short)) return false;
    const rest = long.slice(short.length);
    return SUBTITLE_STARTS.some((start) => rest.startsWith(start));
}

/**
 * The same show: equal titles, one title the other plus a season subtitle
 * («Ужасов: Отель»), or equal first-language parts of bilingual titles
 * («Укрытие / Бункер» and «Укрытие»), as on Android.
 */
export function isSameStalkerShow(a: string, b: string): boolean {
    const x = a.trim().toLowerCase();
    const y = b.trim().toLowerCase();
    if (!x || !y) return false;
    if (looseKeys(x, y)) return true;
    const lx = leftPart(x);
    const ly = leftPart(y);
    return (
        (lx !== x || ly !== y) &&
        lx.length >= MIN_BASE &&
        ly.length >= MIN_BASE &&
        looseKeys(lx, ly)
    );
}

/** Search texts for finding the other seasons: full title, then shorter forms. */
export function stalkerSeasonSearchQueries(title: string): string[] {
    const base = stalkerSeriesBaseTitle(title);
    return Array.from(
        new Set(
            [
                base,
                leftPart(base),
                leftPart(base).split(':')[0].trim(),
            ].filter((query) => query.length >= 2)
        )
    );
}

export function siblingSeasonsFromRows(
    rows: readonly StalkerSeasonRowLike[],
    title: string
): StalkerGroupedSeason[] {
    const wanted = stalkerSeriesBaseTitle(title);
    if (!wanted) return [];
    const seasons: StalkerGroupedSeason[] = [];
    for (const row of rows) {
        const base = stalkerSeriesBaseTitle(
            typeof row.name === 'string' && row.name ? row.name : row.o_name
        );
        const baseOriginal = stalkerSeriesBaseTitle(row.o_name);
        if (!isSameStalkerShow(base, wanted) && !isSameStalkerShow(baseOriginal, wanted)) {
            continue;
        }
        const season = seasonOfRow(row);
        if (season) seasons.push(season);
    }
    return mergeSeasons([], seasons);
}

/** Category titles that hold series on a portal without a series section. */
export function isStalkerSeriesCategoryTitle(title: unknown): boolean {
    return (
        typeof title === 'string' &&
        /сериал|серіал|serial|series|сезон|мини-?сериал|телесериал|tv\s*show|дорам/i.test(
            title
        )
    );
}

/** Category ids of the film catalogue shown in the series section. */
export const STALKER_VOD_SERIES_CATEGORY_PREFIX = 'vod:';

export function toVodSeriesCategoryId(id: string): string {
    return `${STALKER_VOD_SERIES_CATEGORY_PREFIX}${id}`;
}

export function fromVodSeriesCategoryId(id: unknown): string | null {
    const value = String(id ?? '');
    return value.startsWith(STALKER_VOD_SERIES_CATEGORY_PREFIX)
        ? value.slice(STALKER_VOD_SERIES_CATEGORY_PREFIX.length)
        : null;
}

/**
 * Per portal: whether it has a series section of its own. `false` means its
 * series live in the film catalogue and are moved to the series section.
 */
const nativeSeriesByPortal = new Map<string, boolean>();

export function setStalkerNativeSeries(portalKey: string, has: boolean): void {
    if (portalKey) nativeSeriesByPortal.set(portalKey, has);
}

export function getStalkerNativeSeries(portalKey: string): boolean | undefined {
    return nativeSeriesByPortal.get(portalKey);
}
