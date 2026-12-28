/**
 * What this computer tells the account about one source and what the site
 * tells it back (yai-cloud docs/SYNC_API.md §17).
 */
import { createHash } from 'node:crypto';
import { AccountApi, AccountApiError } from './client';
import { SessionData, SourceReportState } from './session';

const NEWS_MAX = 50;
const NAME_MAX = 80;
/** An item the provider added this long before the last look is not news. */
const ADDED_SLACK_MS = 3 * 24 * 60 * 60 * 1000;
const YIELD_EVERY = 5_000;
/** Beyond this the guide coverage is not counted: it is not worth the time. */
const MATCH_MAX = 30_000;
/** One call: a large request reads the guide's channel list once. */
const MATCH_BATCH = MATCH_MAX;

/** A title, optionally with the time the provider added it (ms). */
export type Named = string | [string, number];

export interface ReportInput {
    localId: string;
    playlistAt?: number;
    epgAt?: number;
    channels?: Named[];
    movies?: Named[];
    series?: Named[];
    /** Guide lookup key of every channel, when the guide is loaded. */
    channelKeys?: string[];
    epgSourceUrls?: string[];
    withEpg?: number;
    /** The catalogue is in the local database (Xtream). */
    fromCatalogue?: boolean;
}

export interface Catalogue {
    channels: Named[];
    movies: Named[];
    series: Named[];
    channelKeys: string[];
}

export interface SeenNames {
    at: number;
    channels?: string[];
    movies?: string[];
    series?: string[];
}

export interface ReportPorts {
    device: string;
    catalogue(localId: string): Promise<Catalogue>;
    countWithEpg(keys: string[], sourceUrls: string[]): Promise<number>;
    readSeen(recordId: string): Promise<SeenNames | null>;
    writeSeen(recordId: string, seen: SeenNames): Promise<void>;
}

export type ReportResult =
    | 'sent'
    | 'unchanged'
    | 'conflict'
    | 'empty'
    | 'unlinked'
    | 'old-server';

export const pause = () => new Promise<void>((resolve) => setImmediate(resolve));

const nameOf = (item: Named) => (Array.isArray(item) ? item[0] : item);
const addedOf = (item: Named) => (Array.isArray(item) ? item[1] : 0);

function hashOf(name: string): string {
    return createHash('sha1')
        .update(name.trim().toLowerCase())
        .digest('hex')
        .slice(0, 12);
}

export async function diffNames(
    items: Named[],
    seen: string[] | undefined,
    lookedAt: number
): Promise<{ fresh: string[]; hashes: string[] }> {
    const known = new Set(seen ?? []);
    const hashes = new Set<string>();
    const fresh = new Set<string>();
    let n = 0;
    for (const item of items) {
        if (++n % YIELD_EVERY === 0) await pause();
        const name = nameOf(item).trim();
        if (!name) continue;
        const hash = hashOf(name);
        hashes.add(hash);
        // The first look at a source is not news.
        if (!known.size || known.has(hash) || fresh.size >= NEWS_MAX) continue;
        const added = addedOf(item);
        if (added && added < lookedAt - ADDED_SLACK_MS) continue;
        fresh.add(name.slice(0, NAME_MAX));
    }
    return { fresh: [...fresh], hashes: [...hashes] };
}

export function countWithEpgIn(
    resolve: (keys: string[], sourceUrls: string[]) => Promise<Set<string>>
) {
    return async (keys: string[], sourceUrls: string[]): Promise<number> => {
        const unique = [...new Set(keys.map((key) => key.trim()).filter(Boolean))];
        const matched = new Set<string>();
        for (let i = 0; i < unique.length; i += MATCH_BATCH) {
            const found = await resolve(unique.slice(i, i + MATCH_BATCH), sourceUrls);
            for (const key of found) matched.add(key);
            await pause();
        }
        return keys.filter((key) => matched.has(key.trim())).length;
    };
}

function atLeast(version: string, wanted: [number, number, number]): boolean {
    const parts = version.split('.').map((part) => parseInt(part, 10) || 0);
    for (let i = 0; i < 3; i++) {
        if ((parts[i] ?? 0) !== wanted[i]) return (parts[i] ?? 0) > wanted[i];
    }
    return true;
}

let checked: { api: AccountApi; at: number; ok: boolean } | undefined;

/** The new record kinds go only to a server that knows them (1.5.0+). */
export async function serverTakesReports(api: AccountApi, now: number): Promise<boolean> {
    if (checked && checked.api === api && now - checked.at < 3_600_000) return checked.ok;
    try {
        const health = await api.health();
        checked = { api, at: now, ok: atLeast(String(health.version ?? '0'), [1, 5, 0]) };
        return checked.ok;
    } catch {
        return false;
    }
}

function withoutTime(data: Record<string, unknown>): string {
    const { at: _at, ...rest } = data;
    return JSON.stringify(rest);
}

export async function reportSource(
    state: SessionData,
    input: ReportInput,
    api: AccountApi,
    token: string,
    ports: ReportPorts,
    now: number
): Promise<ReportResult> {
    const link = state.sourceLinks.find((item) => item.localId === input.localId);
    const main = state.profileLinks.find((item) => item.isMain);
    const profileId = link?.profileId ?? main?.serverId;
    if (!link || !profileId) return 'unlinked';
    if (!(await serverTakesReports(api, now))) return 'old-server';

    const catalogue = input.fromCatalogue
        ? await ports.catalogue(input.localId)
        : undefined;
    const lists = {
        channels: catalogue?.channels ?? input.channels,
        movies: catalogue?.movies ?? input.movies,
        series: catalogue?.series ?? input.series,
    };
    if (!lists.channels?.length && !lists.movies?.length && !lists.series?.length) {
        return 'empty';
    }

    state.sourceReports = state.sourceReports ?? {};
    const rid = link.recordId;
    const stored: SourceReportState = (state.sourceReports[rid] ??= {});
    const previous = stored.status?.data ?? {};
    const seen = await ports.readSeen(rid);
    const nextSeen: SeenNames = { ...(seen ?? { at: now }), at: now };
    const data: Record<string, unknown> = { source: rid, device: ports.device, at: now };
    if (input.playlistAt) data['playlistAt'] = input.playlistAt;
    if (input.epgAt) data['epgAt'] = input.epgAt;

    let anyNew = false;
    const fresh: Record<string, string[]> = {};
    for (const [kind, key] of [
        ['channels', 'newChannels'],
        ['movies', 'newMovies'],
        ['series', 'newSeries'],
    ] as const) {
        const list = lists[kind];
        if (!list) continue;
        data[kind] = list.length;
        if (!list.length) continue;
        const diff = await diffNames(list, seen?.[kind], seen?.at ?? now);
        nextSeen[kind] = diff.hashes;
        fresh[key] = diff.fresh;
        anyNew = anyNew || diff.fresh.length > 0;
    }
    if (anyNew) {
        Object.assign(data, fresh, { newAt: now });
    } else {
        for (const key of ['newChannels', 'newMovies', 'newSeries', 'newAt']) {
            if (previous[key] !== undefined) data[key] = previous[key];
        }
    }

    const channels = lists.channels?.length ?? 0;
    const keys = catalogue?.channelKeys ?? input.channelKeys;
    let withEpg = input.withEpg;
    if (input.epgAt && channels && keys?.length && keys.length <= MATCH_MAX) {
        withEpg = await ports.countWithEpg(keys, input.epgSourceUrls ?? []);
    }
    if (input.epgAt && channels && withEpg !== undefined) {
        data['withEpg'] = Math.min(withEpg, channels);
        data['noEpg'] = channels - Math.min(withEpg, channels);
    }

    const signature = withoutTime(data);
    if (stored.sent === signature) return 'unchanged';
    let result;
    try {
        result = await api.postSync(token, [
            {
                id: `st_${rid}`,
                profileId,
                kind: 'source_status',
                baseRev: stored.status?.rev ?? 0,
                data,
            },
        ]);
    } catch (error) {
        if (error instanceof AccountApiError && error.code === 'bad_request') checked = undefined;
        throw error;
    }
    const applied = result.applied.find((item) => item.id === `st_${rid}`);
    if (!applied) {
        // Another device wrote first: take its revision and send next time.
        const server = result.conflicts.find((item) => item.id === `st_${rid}`)?.server;
        stored.status = { rev: server?.rev ?? 0, data: server?.data ?? {} };
        return 'conflict';
    }
    stored.status = { rev: applied.rev, data };
    stored.sent = signature;
    // Names are remembered only once the server has the news about them.
    await ports.writeSeen(rid, nextSeen);
    return 'sent';
}
