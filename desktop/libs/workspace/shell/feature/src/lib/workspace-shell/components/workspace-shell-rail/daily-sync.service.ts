import { Injectable, Injector, inject, signal } from '@angular/core';
import { MatSnackBar } from '@angular/material/snack-bar';
import { TranslateService } from '@ngx-translate/core';
import { PlaylistEpgToolsService } from '@iptvnator/playlist/shared/ui';
import { DEFAULT_DAILY_MODE } from '@iptvnator/services';
import type { PlaylistMeta } from '@iptvnator/shared/interfaces';
import { StalkerSyncService } from './stalker-sync.service';

export type DailySyncMode = 'off' | 'all' | 'channels' | 'ask' | 'startup';

const MODE_KEY = 'yai.dailySync.mode';
const LAST_KEY = 'yai.dailySync.last';
const START_HOUR = 6;
const IN_SHELL = typeof window !== 'undefined' && 'TvShell' in window;
const CHECK_MS = 10 * 60 * 1000;
/** «При запуске»: a minute later, so the app and its playlist open first. */
const STARTUP_DELAY_MS = 60_000;

function read(key: string): string | null {
    try {
        return localStorage.getItem(key);
    } catch {
        return null;
    }
}

function write(key: string, value: string): void {
    try {
        localStorage.setItem(key, value);
    } catch {
        /* storage is only a convenience */
    }
}

/**
 * «Ежедневное обновление»: once a day, from 06:00 and while the app is open,
 * refreshes the open playlist (and its guide), or asks first. The «startup»
 * mode does the same once per app launch.
 */
@Injectable({ providedIn: 'root' })
export class DailySyncService {
    private readonly injector = inject(Injector);
    private readonly snackBar = inject(MatSnackBar);
    private readonly translate = inject(TranslateService);
    readonly mode = signal<DailySyncMode>(
        (read(MODE_KEY) as DailySyncMode | null) ?? DEFAULT_DAILY_MODE
    );
    private timer: ReturnType<typeof setInterval> | null = null;
    private getPlaylist: () => PlaylistMeta | null = () => null;

    setMode(mode: DailySyncMode): void {
        this.mode.set(mode);
        write(MODE_KEY, mode);
    }

    /** Starts the daily check once; the rail hands over the open playlist. */
    start(getPlaylist: () => PlaylistMeta | null): void {
        this.getPlaylist = getPlaylist;
        if (this.timer) {
            // Another source was opened: its own daily refresh may be due.
            if (IN_SHELL) setTimeout(() => this.check(), 15_000);
            return;
        }
        setTimeout(() => this.check(), 15_000);
        setTimeout(() => this.checkStartup(), STARTUP_DELAY_MS);
        this.timer = setInterval(() => this.check(), CHECK_MS);
    }

    private checkStartup(): void {
        if (this.mode() !== 'startup') return;
        const playlist = this.getPlaylist();
        if (playlist) this.run(playlist, 'all');
    }

    private check(): void {
        const mode = this.mode();
        if (mode === 'off' || mode === 'startup') return;
        const now = new Date();
        if (now.getHours() < START_HOUR) return;
        const today = now.toDateString();
        const playlist = this.getPlaylist();
        if (!playlist) return;
        // The Android shell keeps a date for each source, the desktop one for all.
        const lastKey = IN_SHELL ? `${LAST_KEY}:${playlist._id}` : LAST_KEY;
        if (read(lastKey) === today) return;
        // Added or refreshed since this morning: it has today's channels and guide already.
        const since = new Date(now).setHours(START_HOUR, 0, 0, 0);
        const loadedAt = Math.max(
            Number(playlist.updateDate) || 0,
            Date.parse(String(playlist.importDate ?? '')) || 0
        );
        if (IN_SHELL && loadedAt >= since) {
            write(lastKey, today);
            return;
        }
        if (mode === 'ask') {
            write(lastKey, today);
            this.snackBar
                .open(
                    this.translate.instant('SYNC.DAILY_ASK_TEXT'),
                    this.translate.instant('SYNC.DAILY_ASK_ACTION'),
                    { duration: 20_000 }
                )
                .onAction()
                .subscribe(() => this.run(playlist, 'all'));
            return;
        }
        write(lastKey, today);
        this.run(playlist, mode === 'channels' ? 'channels' : 'all');
    }

    private run(playlist: PlaylistMeta, scope: 'all' | 'channels'): void {
        // A Stalker portal has no playlist file: it is read from the portal.
        if (playlist.macAddress) {
            void this.injector
                .get(StalkerSyncService)
                .sync(playlist, scope === 'all' ? 'portal' : 'live');
            return;
        }
        const tools = this.injector.get(PlaylistEpgToolsService);
        if (tools.canRefreshPlaylist(playlist)) tools.refreshPlaylist(playlist);
        if (scope === 'all' && tools.epgUrlsOf(playlist).length > 0) {
            void tools.refreshEpg(playlist);
        }
    }
}
