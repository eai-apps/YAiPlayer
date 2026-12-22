import { ipcMain } from 'electron';
import { getDatabase } from '../database/connection';
import { databaseWorkerClient } from '../services/database-worker-client';
import { store } from '../services/store.service';
import { journal } from '../services/error-journal';
import { normalizeEpgDaysAhead } from '../workers/epg-import-window';

/**
 * How much programme guide YAiPlayer keeps (like the Android player):
 * - back: as deep as the provider's archive (the deepest catch-up the loaded
 *   channels report, up to 14 days); channels without archive → 3 days.
 *   The user can fix it to 3 / 7 / 14 in Settings → EPG ("Авто" by default).
 * - ahead: everything the provider sends (up to three weeks), or 3 days.
 * Once a day the guide outside that window is removed and the database is
 * compacted.
 */
const EPG_DAYS_BACK = 'EPG_DAYS_BACK';
const EPG_AUTO_DAYS_BACK = 'EPG_AUTO_DAYS_BACK';
const EPG_DAYS_AHEAD = 'EPG_DAYS_AHEAD';
const EPG_LAST_CLEANUP = 'EPG_LAST_CLEANUP';
const WEEK_MS = 24 * 60 * 60 * 1000; // cleaned daily (the name stays from the weekly version)

type Store = { get(key: string): unknown; set(key: string, value: unknown): void };
const conf = store as unknown as Store;

export function resolveEpgDaysBack(): number {
    const fixed = Number(conf.get(EPG_DAYS_BACK));
    if (fixed === 3 || fixed === 7 || fixed === 14) return fixed;
    const auto = Number(conf.get(EPG_AUTO_DAYS_BACK));
    return Number.isFinite(auto) && auto > 0 ? Math.min(14, Math.ceil(auto)) : 3;
}

export function resolveEpgDaysAhead(): number {
    return normalizeEpgDaysAhead(conf.get(EPG_DAYS_AHEAD));
}

export function persistEpgWindowSettings(arg: {
    epgDaysAhead?: unknown;
    epgDaysBack?: unknown;
}): void {
    if (arg.epgDaysAhead !== undefined) {
        conf.set(EPG_DAYS_AHEAD, Number(arg.epgDaysAhead) === 3 ? 3 : 7);
    }
    if (arg.epgDaysBack !== undefined) {
        const value = Number(arg.epgDaysBack);
        conf.set(EPG_DAYS_BACK, [3, 7, 14].includes(value) ? value : 0);
    }
}

async function weeklyCleanup(): Promise<void> {
    const last = Number(conf.get(EPG_LAST_CLEANUP)) || 0;
    if (Date.now() - last < WEEK_MS) return;
    conf.set(EPG_LAST_CLEANUP, Date.now());
    try {
        await getDatabase();
        const result = await databaseWorkerClient.request<unknown>(
            'DB_EPG_WINDOW_CLEANUP',
            { daysBack: resolveEpgDaysBack(), daysAhead: resolveEpgDaysAhead() }
        );
        journal('info', 'epg-cleanup', result);
    } catch (error) {
        journal('warn', 'epg-cleanup', error);
    }
}

let registered = false;

export function registerEpgWindow(): void {
    if (registered) return;
    registered = true;
    // The renderer reports the deepest archive (days) of the channels it
    // has loaded; it is the "Авто" depth.
    ipcMain.handle('YAI_EPG_WINDOW', (_event, command: unknown) => {
        const days = Number((command as { autoDaysBack?: unknown })?.autoDaysBack);
        if (Number.isFinite(days) && days >= 0) {
            conf.set(EPG_AUTO_DAYS_BACK, Math.min(14, Math.ceil(days)));
        }
        return {
            daysBack: resolveEpgDaysBack(),
            daysAhead: resolveEpgDaysAhead(),
        };
    });
    // Not during startup: fifteen minutes later, when the app is idle.
    setTimeout(() => void weeklyCleanup(), 15 * 60 * 1000).unref?.();
}
