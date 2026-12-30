/**
 * A portal that keeps a whole show in one film-catalogue row lists its episodes
 * as codes (`1000000 + season * 1000 + episode`) and mints a link only for
 * `cmd=/media/<row id>.mpg&series=<code>` (docs/STALKER_SERIES.md).
 */
const SCHEME = 'stalker-media-episode://';

export interface StalkerMediaEpisodeRef {
    movieId: string;
    code: number;
    /** The row's own command, for portals that want the older request. */
    cmd: string;
}

/** Season and episode of a portal code; null for a plain episode number. */
export function splitStalkerEpisodeCode(
    code: number
): { season: number; episode: number } | null {
    if (code <= 1_000_000 || code >= 2_000_000) return null;
    const season = Math.floor((code - 1_000_000) / 1000);
    const episode = code % 1000;
    return season >= 1 && episode >= 1 ? { season, episode } : null;
}

export function stalkerMediaEpisodeRef(
    movieId: string,
    code: number,
    cmd: string
): string {
    return `${SCHEME}${movieId}/${code}/${cmd}`;
}

export function parseStalkerMediaEpisodeRef(
    stored: string
): StalkerMediaEpisodeRef | null {
    const match = /^stalker-media-episode:\/\/([^/]+)\/(\d+)\/(.+)$/s.exec(
        stored
    );
    return match
        ? { movieId: match[1], code: Number(match[2]), cmd: match[3] }
        : null;
}

interface CodedSeason {
    id: string;
    name: string;
    cmd?: string;
    series: number[];
    seasonNumber?: number;
    movieId?: string;
}

/** One row holding every season becomes one entry per season. */
export function splitCodedSeasons<T extends CodedSeason>(seasons: T[]): T[] {
    const split = (season: T): T[] => {
        const bySeason = new Map<number, number[]>();
        for (const code of season.series) {
            const parts = splitStalkerEpisodeCode(code);
            if (!parts) return [season];
            bySeason.set(parts.season, [
                ...(bySeason.get(parts.season) ?? []),
                code,
            ]);
        }
        if (!bySeason.size) return [season];
        return [...bySeason]
            .sort(([a], [b]) => a - b)
            .map(([seasonNumber, series]) => ({
                ...season,
                id: `${season.id}:${seasonNumber}`,
                name: `S${seasonNumber}`,
                series: [...series].sort((a, b) => a - b),
                seasonNumber,
            }));
    };
    return seasons.reduce<T[]>((all, season) => all.concat(split(season)), []);
}

/** What one entry of a season's `series` list means: number, link and saved id. */
export function stalkerSeasonEpisode(season: CodedSeason, code: number) {
    const coded = splitStalkerEpisodeCode(code);
    const cmd = String(season.cmd ?? '');
    return {
        episodeNum: coded?.episode ?? code,
        // A film-catalogue show is asked for by its row id, not its file.
        command:
            season.movieId && (coded || cmd.includes('://'))
                ? stalkerMediaEpisodeRef(season.movieId, code, cmd)
                : season.cmd,
        // Coded rows keep their ids when the portal swaps the row's file.
        trackingSeed: coded ? String(season.movieId ?? '') : cmd,
    };
}

/**
 * `create_link` for `/media/<row>.mpg` with the episode code, as the set-top box
 * does. A portal with plain numbers that refuses it is asked with the row's cmd.
 */
export async function resolveStalkerMediaEpisode<
    T extends { streamUrl: string },
>(
    ref: StalkerMediaEpisodeRef,
    link: (cmd: string) => Promise<T>,
    pin: (url: string, episode: number) => string
): Promise<T> {
    const plain = !splitStalkerEpisodeCode(ref.code);
    const ask = async (cmd: string) => {
        const result = await link(cmd);
        return plain
            ? { ...result, streamUrl: pin(result.streamUrl, ref.code) }
            : result;
    };
    try {
        return await ask(`/media/${ref.movieId}.mpg`);
    } catch (error) {
        if (!plain || !ref.cmd.includes('/')) throw error;
        return ask(ref.cmd);
    }
}

export function toEpisodeNumber(value: unknown): number {
    if (typeof value === 'number') {
        return Number.isFinite(value) ? value : 0;
    }
    if (typeof value === 'string') {
        const parsed = Number(value);
        return Number.isFinite(parsed) ? parsed : 0;
    }
    return 0;
}

export function toSeriesNumbers(values: unknown[] | undefined): number[] {
    if (!Array.isArray(values)) {
        return [];
    }
    return values
        .map((value) => toEpisodeNumber(value))
        .filter((value) => value > 0);
}
