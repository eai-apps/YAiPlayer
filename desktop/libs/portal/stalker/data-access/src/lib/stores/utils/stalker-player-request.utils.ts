import { DataService } from '@iptvnator/services';
import {
    parseStalkerMediaEpisodeRef,
    resolveStalkerMediaEpisode,
} from '../../stalker-media-episode';
import {
    isStalkerStreamCredentialSafe,
    PlaylistMeta,
    StalkerPortalActions,
    StalkerPortalItem,
} from '@iptvnator/shared/interfaces';
import { StalkerSessionService } from '../../stalker-session.service';
import { StalkerContentTypes } from '../../stalker-content-types';
import { StalkerContentType } from '../stalker-store.contracts';
import {
    hasStalkerLinkFlagEvidence,
    resolveStalkerStaticPlaybackUrl,
    type StalkerLinkFlagSource,
} from './stalker-link-semantics.utils';
import { resolveStalkerPlaybackUrl } from './stalker-playback-command.utils';
import {
    ensureStalkerSession,
    executeStalkerRequest,
    type StalkerPortalRepairApi,
} from './stalker-request.utils';

export interface StalkerPlayerResponse {
    js?: {
        error?: string;
        cmd?: string;
        data?: Array<{
            id?: string | number;
            video_id?: string | number;
            is_file?: unknown;
            cmd?: string;
        }>;
        account_info?: {
            expire_date?: string | number;
        };
    };
}

export interface StalkerPlayerRequestDeps {
    dataService: DataService;
    stalkerSession: StalkerSessionService;
    portalRepair?: StalkerPortalRepairApi;
}

export interface StalkerPlayableItemLike
    extends StalkerPortalItem, StalkerLinkFlagSource {
    cmd?: string;
    has_files?: unknown;
}

interface StalkerPlaybackLinkOptions {
    playlist: PlaylistMeta;
    selectedContentType: StalkerContentType;
    cmd: string;
    series?: number;
    forcedContentType?: StalkerContentType;
    freshLink?: boolean;
    /**
     * The catalog row this `cmd` came from. Without it every playback
     * mints a temporary link; with it, rows that set neither
     * `use_http_tmp_link` nor `use_load_balancing` play their static
     * `cmd` and never touch the portal.
     */
    linkFlags?: StalkerLinkFlagSource | null;
}

export async function fetchStalkerPlaybackLink(
    deps: StalkerPlayerRequestDeps,
    options: StalkerPlaybackLinkOptions
): Promise<string> {
    const { streamUrl } = await resolveStalkerPlaybackLink(deps, options);
    // A referenced episode is already pinned by its own code.
    return options.series !== undefined &&
        !parseStalkerMediaEpisodeRef(options.cmd)
        ? pinStalkerEpisodeInUrl(streamUrl, options.series)
        : streamUrl;
}

/**
 * A channel whose cmd is already a whole address (`http://host/name/mpegts`,
 * `http://host/a/b/3696`) is played as it is when the portal mints no link,
 * even on rows it marked for a temporary one (as the Android app does).
 */
export async function resolveStalkerPlaybackLink(
    deps: StalkerPlayerRequestDeps,
    options: StalkerPlaybackLinkOptions
): Promise<{ streamUrl: string; requiresFreshStreamUrl: boolean }> {
    try {
        return await requestStalkerPlaybackLink(deps, options);
    } catch (error) {
        const direct =
            options.forcedContentType === 'itv' && options.series === undefined
                ? directStalkerChannelUrl(options.cmd)
                : null;
        if (!direct) throw error;
        console.warn('[stalker] no link for a channel, playing its address');
        return { streamUrl: direct, requiresFreshStreamUrl: false };
    }
}

async function requestStalkerPlaybackLink(
    deps: StalkerPlayerRequestDeps,
    options: StalkerPlaybackLinkOptions
): Promise<{ streamUrl: string; requiresFreshStreamUrl: boolean }> {
    const episode = parseStalkerMediaEpisodeRef(options.cmd);
    if (episode) {
        return resolveStalkerMediaEpisode(
            episode,
            (cmd) =>
                resolveStalkerPlaybackLink(deps, {
                    ...options,
                    cmd,
                    series: episode.code,
                    forcedContentType: 'vod',
                }),
            pinStalkerEpisodeInUrl
        );
    }

    // An episode is selected server-side by the `series` parameter, so a
    // series request has no static answer even when the parent row is
    // unflagged — the static `cmd` addresses the series, not the episode.
    if (options.series === undefined && !options.freshLink) {
        const staticUrl = resolveStalkerStaticPlaybackUrl(
            options.linkFlags,
            options.cmd
        );
        if (staticUrl) {
            // Returning here skips the request that used to authenticate.
            // Not every caller has a warm session: the global collection
            // detail sets the playlist and the item straight from a persisted
            // row, with no catalog load in between, so a VOD opened from
            // Favorites on a cold start would play a same-host gated stream
            // without a Bearer token. Warming at this single choke point
            // covers ITV, VOD, radio and downloads alike.
            // Classify BEFORE authenticating. A stream on a foreign host never
            // needs the portal session, and warming it anyway would block
            // playback behind a handshake worth up to 15 s per request against
            // a slow or offline portal (`stalker.events.ts`) for a result that
            // is then discarded — the CDN is reachable even when the portal is
            // not.
            if (
                !isStalkerStreamCredentialSafe(
                    options.playlist.portalUrl ?? '',
                    staticUrl
                )
            ) {
                return { streamUrl: staticUrl, requiresFreshStreamUrl: false };
            }

            // Portal-owned: it may be gated on the Bearer token, and minting
            // the link used to be what established the session. Without a
            // usable one, serving this would be serving a known 401 — fall
            // back to the request path instead, which both mints a URL that
            // carries its own token and is the only path that can observe a
            // failure and trigger the lazy portal repair.
            if (await ensureStalkerSession(deps, options.playlist)) {
                return { streamUrl: staticUrl, requiresFreshStreamUrl: false };
            }
        }
    }

    const contentType =
        options.forcedContentType ?? options.selectedContentType;
    const isVodLink = contentType === 'vod' || Boolean(options.series);

    // Attempt 1: the full parameter set. Attempt 2 (only when the portal
    // answered with no `cmd`): the token is dropped and renegotiated, and the
    // request carries exactly the parameters the Android client sends —
    // some portals answer an empty `cmd` to a stale token or to the extra
    // `download` flag, and Android treats an empty answer as "token expired".
    for (let attempt = 0; attempt < 2; attempt += 1) {
        if (attempt === 1) {
            deps.stalkerSession.clearCachedToken(options.playlist._id);
        }
        const response = await executeStalkerRequest<StalkerPlayerResponse>(
            deps,
            options.playlist,
            {
                action: StalkerContentTypes[contentType].getLink,
                cmd: options.cmd,
                type: options.series ? 'vod' : contentType,
                disable_ad: '0',
                // Android sends it on every create_link; some portals mint
                // the film token only with it.
                ...(isVodLink ? { forced_storage: '0' } : {}),
                // Android never sends `download`; a portal that answers
                // `nothing_to_play` to it (operator's film portal) plays the
                // same film without it. Live keeps its first-attempt flag.
                ...(attempt === 0 && !isVodLink ? { download: '0' } : {}),
                JsHttpRequest: '1-xml',
                ...(options.series ? { series: String(options.series) } : {}),
                // Second try of a film/episode: the request as Android sends
                // it (headers and cmd encoding), see stalker.events.ts.
                ...(attempt === 1 && isVodLink ? { androidIdentity: '1' } : {}),
            }
        );

        // Some portals add `error: nothing_to_play` to an answer that still
        // carries the tokenised link; Android reads only `cmd` and plays it.
        const answeredCmd = String(response.js?.cmd ?? '');
        const answeredWithLink =
            isVodLink && /[?&]\w*token=[^&\s]+/i.test(answeredCmd);

        if (response.js?.error && !answeredWithLink) {
            console.warn(
                `[stalker] create_link refused answer: ${JSON.stringify(
                    response.js
                )
                    .replace(
                        /(token|password|pass|mac)(["=:\s]+)[^"&,}]*/gi,
                        '$1$2***'
                    )
                    .slice(0, 300)}`
            );
            // The portal itself refused (e.g. `nothing_to_play`). The second
            // attempt renegotiates the token before giving up, as Android
            // does on an empty answer.
            console.warn(
                `[stalker] create_link attempt ${attempt + 1}${attempt === 1 && isVodLink ? ' (android identity)' : ''} refused by the portal: ${String(response.js.error).slice(0, 120)}; type=${
                    options.series ? 'vod' : contentType
                } cmdKind=${/^https?:/i.test(options.cmd) ? 'url' : options.cmd.slice(0, 12)}`
            );
            if (attempt === 1) throw new Error(response.js.error);
            continue;
        }

        // Applied AFTER the request on purpose: a lazy repair may have moved
        // the endpoint during this very call, and a relative `js.cmd`
        // (`/media/...`) must resolve against the endpoint that actually
        // answered — not the activation-time snapshot in options.playlist.
        const effectivePlaylist = deps.portalRepair
            ? deps.portalRepair.applyOverride(options.playlist)
            : options.playlist;

        const streamUrl = resolveStalkerPlaybackUrl(
            effectivePlaylist.portalUrl ?? '',
            options.cmd,
            response.js?.cmd ?? ''
        );

        if (streamUrl) {
            return { streamUrl, requiresFreshStreamUrl: true };
        }

        // What the portal really answered goes to the log (secrets masked),
        // so a refusal can be read instead of guessed.
        try {
            const shape = JSON.stringify(response ?? null)
                .replace(
                    /(token|password|pass|mac)(["=:\s]+)[^"&,}]*/gi,
                    '$1$2***'
                )
                .slice(0, 400);
            console.warn(
                `[stalker] create_link attempt ${attempt + 1} gave no link; type=${
                    options.series ? 'vod' : contentType
                } cmdKind=${/^https?:/i.test(options.cmd) ? 'url' : options.cmd.slice(0, 12)} answer=${shape}`
            );
        } catch {
            /* logging only */
        }
    }

    throw new Error('nothing_to_play');
}

export function directStalkerChannelUrl(cmd: string): string | null {
    // The same rule as a row without temporary links: a whole http address on
    // a real host; "…/ch/<n>" is the portal's placeholder.
    const url = resolveStalkerStaticPlaybackUrl(
        { use_http_tmp_link: '0', use_load_balancing: '0' },
        cmd
    );
    return url && !/\/ch\/\d+_?$/.test(new URL(url).pathname) ? url : null;
}

export async function fetchStalkerMovieFileId(
    deps: StalkerPlayerRequestDeps,
    playlist: PlaylistMeta,
    movieId: string
): Promise<string | null> {
    const response = await executeStalkerRequest<StalkerPlayerResponse>(
        deps,
        playlist,
        {
            action: StalkerPortalActions.GetOrderedList,
            type: 'vod',
            movie_id: movieId,
            p: '1',
        }
    );

    // Some portals ignore movie_id and answer with the whole film
    // catalogue. Its first row is another film, so playing it gave "content
    // not available". Accept only a row that belongs to this movie.
    const rows = Array.isArray(response?.js?.data) ? response.js.data : [];
    const own = rows.find(
        (row) =>
            row != null &&
            (String(row.video_id ?? '') === String(movieId) ||
                // A plain file row carries no catalogue fields; a catalogue
                // row (another film) always has its title and category.
                (!('name' in row) &&
                    !('o_name' in row) &&
                    !('category_id' in row) &&
                    row.video_id === undefined) ||
                row.is_file === true ||
                row.is_file === 1 ||
                row.is_file === '1' ||
                (typeof row.cmd === 'string' &&
                    row.cmd.includes('/media/file_')))
    );
    const fileId = own?.id;
    return fileId == null ? null : String(fileId);
}

export async function fetchStalkerExpireDate(
    deps: StalkerPlayerRequestDeps,
    playlist: PlaylistMeta
): Promise<string> {
    const response = await executeStalkerRequest<StalkerPlayerResponse>(
        deps,
        playlist,
        {
            type: 'account_info',
            action: 'get_main_info',
            JsHttpRequest: '1-xml',
        }
    );

    const expireDate = response?.js?.account_info?.expire_date;
    const numericExpireDate = Number(expireDate);

    if (expireDate && !Number.isNaN(numericExpireDate)) {
        return new Date(numericExpireDate * 1000).toLocaleDateString();
    }

    return expireDate ? String(expireDate) : 'Unknown';
}

/**
 * `S01E05`, `s1e5`, `S01.E05` in the last path segment: season, then the
 * episode digits (group 2).
 */
const EPISODE_MARK = /s(\d{1,3})[._ -]?e(\d{1,4})(?!\d)/i;

/**
 * Portals whose season is one "Custom URL" record (`…/s02/S02E01.mkv`)
 * ignore `series=<n>` and hand back the first episode's file, so every
 * episode played episode one (the operator's bug on Android, 10.11). When
 * the file name names another episode, its digits are replaced; padding and
 * the token query are kept.
 */
export function pinStalkerEpisodeInUrl(url: string, episode: number): string {
    if (!url || !Number.isFinite(episode) || episode <= 0) return url;
    let queryAt = url.search(/[?#]/);
    if (queryAt < 0) queryAt = url.length;
    const path = url.slice(0, queryAt);
    const slash = path.lastIndexOf('/');
    const segment = path.slice(slash + 1);
    const match = EPISODE_MARK.exec(segment);
    if (!match || match.index === undefined) return url;
    const digits = match[2];
    if (Number(digits) === episode) return url;
    const digitsAt = match.index + match[0].length - digits.length;
    const padded = String(episode).padStart(digits.length, '0');
    const nextSegment =
        segment.slice(0, digitsAt) +
        padded +
        segment.slice(digitsAt + digits.length);
    return path.slice(0, slash + 1) + nextSegment + url.slice(queryAt);
}

function isHttpCommand(cmd: string): boolean {
    const stripped = cmd
        .trim()
        .replace(/^(ffmpeg|ffrt\d?|auto)\s+/i, '')
        .trim();
    return /^https?:\/\//i.test(stripped);
}

function directCommandUrl(cmd: string): string {
    return cmd
        .trim()
        .replace(/^(ffmpeg|ffrt\d?|auto)\s+/i, '')
        .trim();
}

/**
 * Film and episode link resolution as the Android player does it:
 * - a film whose cmd already looks like a URL still asks the portal first
 *   (the file server wants the token `create_link` adds) and plays the bare
 *   URL only when the portal gives nothing;
 * - a resolved `/media/file_N.mpg` that the portal refuses is retried with
 *   the row's own cmd;
 * - an episode URL that names another episode is pinned to the requested one.
 */
export async function resolveStalkerVodLinkWithFallbacks(
    deps: StalkerPlayerRequestDeps,
    options: StalkerPlaybackLinkOptions,
    originalCmd: string
): Promise<{ streamUrl: string; requiresFreshStreamUrl: boolean }> {
    const attempts: StalkerPlaybackLinkOptions[] = [];
    // A row that says nothing about temporary links is asked anyway (the
    // operator's portal needs the token create_link adds); explicit flags
    // keep the static rule.
    const filmLooksDirect =
        options.series === undefined &&
        isHttpCommand(options.cmd) &&
        !hasStalkerLinkFlagEvidence(options.linkFlags);
    attempts.push(filmLooksDirect ? { ...options, freshLink: true } : options);
    if (originalCmd && originalCmd !== options.cmd) {
        attempts.push({
            ...options,
            cmd: originalCmd,
            freshLink:
                options.series === undefined &&
                isHttpCommand(originalCmd) &&
                !hasStalkerLinkFlagEvidence(options.linkFlags),
        });
    }

    let lastError: unknown = null;
    for (const attempt of attempts) {
        try {
            const result = await resolveStalkerPlaybackLink(deps, attempt);
            if (
                options.series !== undefined &&
                !parseStalkerMediaEpisodeRef(attempt.cmd)
            ) {
                return {
                    ...result,
                    streamUrl: pinStalkerEpisodeInUrl(
                        result.streamUrl,
                        options.series
                    ),
                };
            }
            return result;
        } catch (error) {
            lastError = error;
            console.warn(
                '[stalker] create_link failed for a film/episode:',
                error instanceof Error ? error.message : String(error)
            );
        }
    }

    const direct = [options.cmd, originalCmd].find(
        (cmd) => cmd && isHttpCommand(cmd)
    );
    if (direct && options.series === undefined) {
        return {
            streamUrl: directCommandUrl(direct),
            requiresFreshStreamUrl: false,
        };
    }
    throw lastError instanceof Error ? lastError : new Error('nothing_to_play');
}
