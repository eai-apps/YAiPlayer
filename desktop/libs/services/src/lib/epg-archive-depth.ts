/**
 * YAiPlayer: how deep the providers' archives go, reported to the desktop
 * process so the programme guide is kept exactly that far back ("Авто" in
 * Settings → EPG). Each source reports the deepest catch-up of its channels
 * when they load; the deepest of all sources is sent (0 = no archive → the
 * guide keeps 3 days). Kept in localStorage so a source that is not opened
 * this session still counts.
 */
const STORAGE_KEY = 'yaiEpgArchiveDepth';
let timer: ReturnType<typeof setTimeout> | null = null;

function read(): Record<string, number> {
    try {
        return JSON.parse(localStorage.getItem(STORAGE_KEY) ?? '{}') ?? {};
    } catch {
        return {};
    }
}

export function reportEpgArchiveDepth(sourceKey: string, days: number): void {
    if (!sourceKey || typeof window === 'undefined') return;
    const bridge = (
        window as unknown as {
            electron?: { yaiEpgWindow?: (command: { autoDaysBack: number }) => Promise<unknown> };
        }
    ).electron?.yaiEpgWindow;
    if (typeof bridge !== 'function') return;
    const depth = Math.max(0, Math.min(14, Math.ceil(Number(days) || 0)));
    const all = read();
    if (all[sourceKey] === depth) return;
    all[sourceKey] = depth;
    try {
        localStorage.setItem(STORAGE_KEY, JSON.stringify(all));
    } catch {
        // private mode: the session value still goes out
    }
    if (timer) clearTimeout(timer);
    timer = setTimeout(() => {
        timer = null;
        const deepest = Math.max(0, ...Object.values(read()));
        void bridge({ autoDaysBack: deepest }).catch(() => undefined);
    }, 2000);
}

/** The deepest of a list of per-channel archive depths. */
export function deepestArchive(days: Iterable<number>): number {
    let deepest = 0;
    for (const value of days) if (value > deepest) deepest = value;
    return deepest;
}
