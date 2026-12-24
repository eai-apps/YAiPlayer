import type {
    ElectronBridgeApi,
    ElectronBridgeEpgFetchResult,
    ElectronBridgeEpgProgress,
} from '@iptvnator/shared/interfaces';

/**
 * The programme guide of the Android shell (Navi). It answers the desktop
 * preload's guide methods from the shell's own database, over the loopback
 * server, and is not `window.electron`: every runtime check would then take the
 * Electron path.
 */
type EpgMethod =
    | 'setEpgEnabled'
    | 'fetchEpg'
    | 'forceFetchEpg'
    | 'cancelEpgFetch'
    | 'checkEpgFreshness'
    | 'clearEpgData'
    | 'clearEpgDataForSource'
    | 'reconcileEpgSources'
    | 'getChannelPrograms'
    | 'getCurrentProgramsBatch'
    | 'getEpgChannelMetadata'
    | 'getEpgChannels'
    | 'getEpgProgramsForChannels'
    | 'getEpgProgramCoverage'
    | 'searchEpgPrograms'
    | 'searchEpgChannels'
    | 'getEpgMapping'
    | 'getEpgMappingsBatch'
    | 'setEpgMapping'
    | 'deleteEpgMapping'
    | 'onEpgProgress'
    | 'yaiEpgWindow';
type ShellEpg = Pick<ElectronBridgeApi, EpgMethod>;

interface ShellProgress extends ElectronBridgeEpgProgress {
    seq: number;
    importId: number;
}

const POLL_MS = 700;
const AUTO_DAYS_KEY = 'naviEpgAutoDays';
const TERMINAL = new Set(['complete', 'error', 'cancelled']);

/** Days of guide to keep; the app sets it from the settings. */
let keptDays: () => { daysBack: number; daysAhead: number } = () => ({
    daysBack: 3,
    daysAhead: 7,
});

export function provideShellEpgDays(
    read: () => { daysBack?: number; daysAhead?: number }
): void {
    keptDays = () => {
        const { daysBack, daysAhead } = read();
        return {
            // -1: as deep as the archive the loaded channels report.
            daysBack: daysBack === -1 ? autoDays() : daysBack || 3,
            daysAhead: daysAhead || 7,
        };
    };
}

function autoDays(): number {
    try {
        return Number(localStorage.getItem(AUTO_DAYS_KEY)) || 3;
    } catch {
        return 3;
    }
}

async function call<T>(name: string, ...args: unknown[]): Promise<T> {
    const response = await fetch(`/api/epg/${name}`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(args.map((arg) => arg ?? null)),
    });
    if (!response.ok) throw new Error(`Programme guide: ${response.status}`);
    return ((await response.json()) as { result: T }).result;
}

function createShellEpg(): ShellEpg {
    const listeners = new Set<(data: ElectronBridgeEpgProgress) => void>();
    const waiting = new Map<number, (event: ShellProgress | null) => void>();
    let last = 0;
    let polling = false;

    const poll = async (): Promise<void> => {
        if (polling) return;
        polling = true;
        try {
            for (;;) {
                const news = await call<{
                    events: ShellProgress[];
                    last: number;
                    active: boolean;
                }>('progress', last);
                last = news.last;
                for (const event of news.events) {
                    for (const listener of listeners) listener(event);
                    if (!TERMINAL.has(event.status)) continue;
                    waiting.get(event.importId)?.(event);
                    waiting.delete(event.importId);
                }
                if (!news.active) break;
                await new Promise((resolve) => setTimeout(resolve, POLL_MS));
            }
        } catch {
            // The next import starts the reading again.
        } finally {
            polling = false;
            // Nothing runs any more: nobody waits for an answer that was missed.
            for (const settle of waiting.values()) settle(null);
            waiting.clear();
        }
    };

    const load = async (
        urls: string[],
        force: boolean
    ): Promise<ElectronBridgeEpgFetchResult> => {
        const { jobs, skipped } = await call<{
            jobs: number[];
            skipped: string[];
        }>('startEpgFetch', urls, force, keptDays());
        const results = jobs.map(
            (id) =>
                new Promise<ShellProgress | null>((resolve) =>
                    waiting.set(id, resolve)
                )
        );
        if (jobs.length) void poll();
        const finished = await Promise.all(results);
        const errors = finished.filter((event) => event?.status === 'error');
        const cancelled = finished.filter(
            (event) => event?.status === 'cancelled'
        );
        const done =
            finished.length - errors.length - cancelled.length + skipped.length;
        return {
            success: done > 0,
            skipped,
            ...(errors.length
                ? { message: errors.map((event) => event?.error).join('; ') }
                : done === 0
                  ? { cancelled: true }
                  : {}),
        };
    };

    return {
        fetchEpg: (urls) => load(urls, false),
        forceFetchEpg: (url) => load([url], true),
        onEpgProgress: (callback) => {
            listeners.add(callback);
            // An import that outlived a page reload is shown again.
            void poll();
        },
        yaiEpgWindow: async ({ autoDaysBack }) => {
            try {
                localStorage.setItem(
                    AUTO_DAYS_KEY,
                    String(Math.min(14, Math.ceil(autoDaysBack)))
                );
            } catch {
                // private mode: the default depth stays
            }
            return keptDays();
        },
        setEpgEnabled: (enabled) => call('setEpgEnabled', enabled),
        cancelEpgFetch: (url, id) => call('cancelEpgFetch', url, id),
        checkEpgFreshness: (urls, hours) =>
            call('checkEpgFreshness', urls, hours),
        clearEpgData: () => call('clearEpgData'),
        clearEpgDataForSource: (url) => call('clearEpgDataForSource', url),
        reconcileEpgSources: (urls, enabled) =>
            call('reconcileEpgSources', urls, enabled),
        getChannelPrograms: (id, options) =>
            call('getChannelPrograms', id, options),
        getCurrentProgramsBatch: (ids, options) =>
            call('getCurrentProgramsBatch', ids, options),
        getEpgChannelMetadata: (ids, options) =>
            call('getEpgChannelMetadata', ids, options),
        getEpgChannels: () => call('getEpgChannels'),
        getEpgProgramsForChannels: (window) =>
            call('getEpgProgramsForChannels', window),
        getEpgProgramCoverage: (window) =>
            call('getEpgProgramCoverage', window),
        searchEpgPrograms: (term, limit) =>
            call('searchEpgPrograms', term, limit),
        searchEpgChannels: (term, limit) =>
            call('searchEpgChannels', term, limit),
        getEpgMapping: (key) => call('getEpgMapping', key),
        getEpgMappingsBatch: (keys) => call('getEpgMappingsBatch', keys),
        setEpgMapping: (key, id, playlist) =>
            call('setEpgMapping', key, id, playlist),
        deleteEpgMapping: (key) => call('deleteEpgMapping', key),
    };
}

let shell: ShellEpg | undefined;

/** The guide methods of this build: the desktop preload, or the Android shell's. */
export function yaiEpgBridge(): Partial<ElectronBridgeApi> | undefined {
    if (typeof window === 'undefined') return undefined;
    if (window.electron) return window.electron;
    if (!('TvShell' in window)) return undefined;
    return (shell ??= createShellEpg());
}
