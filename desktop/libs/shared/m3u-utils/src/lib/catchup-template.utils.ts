/**
 * M3U catch-up URLs, ported from the Android player (`CatchupUrl.kt`), which
 * follows Kodi IPTV Simple. Pure string work, all instants in epoch ms.
 *
 * - `catchup-source` is a template with placeholders (`${start}`, `{utc}`,
 *   `{lutc}`, `{duration:60}`, `{utc:Ymd-H-M}`, `{Y}{m}{d}`, `${(b)yyyyMMdd}`).
 * - `catchup="append"` joins the filled template onto the live URL.
 * - `shift` / `timeshift` / `default` without a template append
 *   `?utc=<start>&lutc=<now>`.
 * - `flussonic*` without a template: the archive is a sibling of the live
 *   playlist (`timeshift_abs-<start>.m3u8`, `archive-<start>-<dur>.ts`).
 * - `xc` / `xtream`: an Xtream panel behind an M3U, via `timeshift.php`.
 */

const START_TOKENS = new Set(['start', 'utc', 'start-timestamp', 'utcstart']);
const END_TOKENS = new Set(['end', 'utcend', 'end-timestamp', 'stop']);
const NOW_TOKENS = new Set([
    'lutc',
    'now',
    'timenow',
    'currenttime',
    'timestamp',
]);
const TOKEN = /\$?\{([A-Za-z_][A-Za-z0-9_-]*)(?::([^}]*))?\}/g;
const LEGACY = /\$\{\((b|e)\)([^}]+?)(?::(utc))?\}/g;
const DATE_LETTERS = 'YmdHMS';
const SHIFT_TEMPLATE = '?utc={utc}&lutc={lutc}';

const two = (value: number) => String(value).padStart(2, '0');

function dateParts(ms: number) {
    const date = new Date(ms);
    return {
        Y: String(date.getUTCFullYear()),
        m: two(date.getUTCMonth() + 1),
        d: two(date.getUTCDate()),
        H: two(date.getUTCHours()),
        M: two(date.getUTCMinutes()),
        S: two(date.getUTCSeconds()),
    } as Record<string, string>;
}

/** Each of Y m d H M S replaced by that UTC field; other characters kept. */
function formatDateLetters(ms: number, format: string): string {
    const parts = dateParts(ms);
    return [...format].map((char) => parts[char] ?? char).join('');
}

/** `yyyy MM dd HH mm ss` (Java pattern) → the same fields in UTC. */
function formatJavaPattern(ms: number, format: string): string {
    const parts = dateParts(ms);
    return format
        .replace(/yyyy/g, parts['Y'])
        .replace(/yy/g, parts['Y'].slice(2))
        .replace(/MM/g, parts['m'])
        .replace(/dd/g, parts['d'])
        .replace(/HH/g, parts['H'])
        .replace(/mm/g, parts['M'])
        .replace(/ss/g, parts['S']);
}

function divided(seconds: number, arg: string): string | null {
    const by = Number(arg);
    return Number.isInteger(by) && by > 0 ? String(Math.floor(seconds / by)) : null;
}

export function fillCatchupTemplate(
    template: string,
    startMs: number,
    endMs: number,
    nowMs: number = Date.now()
): string {
    const legacyFilled = template.replace(
        LEGACY,
        (match, edge: string, fmt: string) => {
            const ms = edge === 'b' ? startMs : endMs;
            if (fmt.toLowerCase() === 'timestamp') return String(Math.floor(ms / 1000));
            if (/y|([MdHms])\1/.test(fmt)) return formatJavaPattern(ms, fmt);
            if ([...fmt].every((c) => !/[A-Za-z]/.test(c) || DATE_LETTERS.includes(c)))
                return formatDateLetters(ms, fmt);
            return match;
        }
    );
    const durationS = Math.max(0, Math.floor((endMs - startMs) / 1000));
    const offsetS = Math.max(0, Math.floor((nowMs - startMs) / 1000));
    return legacyFilled.replace(
        TOKEN,
        (match, raw: string, arg: string | undefined) => {
            const name = raw.toLowerCase();
            const instant = START_TOKENS.has(name)
                ? startMs
                : END_TOKENS.has(name)
                  ? endMs
                  : NOW_TOKENS.has(name)
                    ? nowMs
                    : null;
            if (arg !== undefined) {
                if (instant !== null && arg) return formatDateLetters(instant, arg);
                if (name === 'duration') return divided(durationS, arg) ?? match;
                if (name === 'offset') return divided(offsetS, arg) ?? match;
                return match;
            }
            if (instant !== null) return String(Math.floor(instant / 1000));
            if (name === 'duration') return String(durationS);
            if (name === 'offset') return String(offsetS);
            if (raw.length === 1 && DATE_LETTERS.includes(raw))
                return formatDateLetters(startMs, raw);
            return match;
        }
    );
}

function joinQuery(base: string, fragment: string): string {
    if (!fragment) return base;
    const body = fragment.replace(/^[?&]/, '');
    return base.includes('?') ? `${base}&${body}` : `${base}?${body}`;
}

function flussonic(liveUrl: string, startMs: number, endMs: number): string | null {
    const queryAt = liveUrl.indexOf('?');
    const query = queryAt >= 0 ? liveUrl.slice(queryAt) : '';
    const path = queryAt >= 0 ? liveUrl.slice(0, queryAt) : liveUrl;
    const slash = path.lastIndexOf('/');
    if (slash <= 0) return null;
    const last = path.slice(slash + 1).toLowerCase();
    const prefix = path.slice(0, slash + 1);
    const startS = Math.floor(startMs / 1000);
    const durationS = Math.max(1, Math.floor((endMs - startMs) / 1000));
    if (last.endsWith('.m3u8')) return `${prefix}timeshift_abs-${startS}.m3u8${query}`;
    if (last === 'mpegts' || last.endsWith('.ts'))
        return `${prefix}archive-${startS}-${durationS}.ts${query}`;
    return null;
}

const XC_LIVE_URL =
    /^(https?:\/\/[^/]+)\/(?:live\/)?([^/]+)\/([^/]+)\/(\d+)(?:\.[A-Za-z0-9]+)?$/i;

function xtreamStyle(liveUrl: string, startMs: number, endMs: number): string | null {
    const match = XC_LIVE_URL.exec(liveUrl.split('?')[0]);
    if (!match) return null;
    const minutes = Math.max(1, Math.floor((endMs - startMs) / 60000));
    const p = dateParts(startMs);
    const start = `${p['Y']}-${p['m']}-${p['d']}:${p['H']}-${p['M']}`;
    return `${match[1]}/streaming/timeshift.php?username=${match[2]}&password=${match[3]}&stream=${match[4]}&start=${start}&duration=${minutes}`;
}

/** Whether a channel's catch-up type/source lets a URL be built at all. */
export function canBuildM3uCatchup(
    liveUrl: string | null | undefined,
    type: string | null | undefined,
    source: string | null | undefined
): boolean {
    const kind = type?.trim().toLowerCase() ?? '';
    if (/^https?:\/\//i.test(source?.trim() ?? '')) return true;
    if (source?.trim() && /^https?:\/\//i.test(liveUrl?.trim() ?? ''))
        return true;
    if (!/^https?:\/\//i.test(liveUrl?.trim() ?? '')) return false;
    if (!kind || kind === 'shift' || kind === 'timeshift' || kind === 'default')
        return true;
    if (kind.startsWith('flussonic') || kind === 'fs')
        return flussonic(liveUrl ?? '', 0, 60000) !== null;
    if (kind === 'xc' || kind === 'xtream')
        return xtreamStyle(liveUrl ?? '', 0, 60000) !== null;
    if (kind === 'append') return false;
    return false;
}

export function buildM3uCatchupUrl(
    liveUrl: string,
    type: string | null | undefined,
    source: string | null | undefined,
    startMs: number,
    endMs: number,
    nowMs: number = Date.now()
): string | null {
    const template = source?.trim() || null;
    const kind = type?.trim().toLowerCase() || null;
    const end = endMs > startMs ? endMs : startMs + 60 * 60 * 1000;
    if (template && /^https?:\/\//i.test(template) && !/\{[^}]*\}/.test(template)) {
        // A ready archive URL with literal values: put this programme's
        // times into its utc/lutc parameters.
        try {
            const url = new URL(template);
            url.searchParams.set('utc', String(Math.floor(startMs / 1000)));
            url.searchParams.set('lutc', String(Math.floor(nowMs / 1000)));
            return url.toString();
        } catch {
            return null;
        }
    }
    if (template && kind === 'append' && !/^https?:\/\//i.test(template))
        return joinQuery(liveUrl, fillCatchupTemplate(template, startMs, end, nowMs));
    if (template) {
        // A template that is only a query ("?utc={utc}") is appended too.
        if (/^[?&]/.test(template))
            return joinQuery(liveUrl, fillCatchupTemplate(template, startMs, end, nowMs));
        return fillCatchupTemplate(template, startMs, end, nowMs);
    }
    if (!kind || kind === 'shift' || kind === 'timeshift' || kind === 'default')
        return joinQuery(liveUrl, fillCatchupTemplate(SHIFT_TEMPLATE, startMs, end, nowMs));
    if (kind.startsWith('flussonic') || kind === 'fs') return flussonic(liveUrl, startMs, end);
    if (kind === 'xc' || kind === 'xtream') return xtreamStyle(liveUrl, startMs, end);
    return null;
}
