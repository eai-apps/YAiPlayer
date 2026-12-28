import { Injectable, Injector, inject, signal } from '@angular/core';
import { MatSnackBar } from '@angular/material/snack-bar';
import { TranslateService } from '@ngx-translate/core';
import { PlaylistEpgToolsService } from '@iptvnator/playlist/shared/ui';
import { clearSiteSchedules, readSourceSchedule } from '@iptvnator/services';
import type { PlaylistMeta } from '@iptvnator/shared/interfaces';
import { StalkerSyncService } from './stalker-sync.service';

export type DailySyncMode = 'off' | 'all' | 'channels' | 'ask' | 'startup';

const MODE_KEY = 'yai.dailySync.mode';
const LAST_KEY = 'yai.dailySync.last';
const START_HOUR = 6;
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
        (read(MODE_KEY) as DailySyncMode | null) ?? 'off'
    );
    private timer: ReturnType<typeof setInterval> | null = null;
    private getPlaylist: () => PlaylistMeta | null = () => null;

    setMode(mode: DailySyncMode): void {
        this.mode.set(mode);
        write(MODE_KEY, mode);
        clearSiteSchedules();
    }

    /** Starts the daily check once; the rail hands over the open playlist. */
    start(getPlaylist: () => PlaylistMeta | null): void {
        this.getPlaylist = getPlaylist;
        if (this.timer) return;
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
        if (read(LAST_KEY) === today) return;
        const playlist = this.getPlaylist();
        if (!playlist) return;
        if (mode === 'ask') {
            write(LAST_KEY, today);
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
        write(LAST_KEY, today);
        this.run(playlist, mode === 'channels' ? 'channels' : 'all');
    }

    private run(playlist: PlaylistMeta, scope: 'all' | 'channels'): void {
        // What the site set for this source is left to its own schedule.
        const own = readSourceSchedule(playlist._id);
        const guide = scope === 'all' && !own.epg;
        // A Stalker portal has no playlist file: it is read from the portal.
        if (playlist.macAddress) {
            if (own.playlist) return;
            void this.injector
                .get(StalkerSyncService)
                .sync(playlist, guide ? 'portal' : 'live');
            return;
        }
        const tools = this.injector.get(PlaylistEpgToolsService);
        if (!own.playlist && tools.canRefreshPlaylist(playlist)) {
            tools.refreshPlaylist(playlist);
        }
        if (guide && tools.epgUrlsOf(playlist).length > 0) {
            void tools.refreshEpg(playlist);
        }
    }
}
