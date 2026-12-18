import { Injectable, Injector, inject, signal } from '@angular/core';
import { MatSnackBar } from '@angular/material/snack-bar';
import { TranslateService } from '@ngx-translate/core';
import { PlaylistEpgToolsService } from '@iptvnator/playlist/shared/ui';
import type { PlaylistMeta } from '@iptvnator/shared/interfaces';

export type DailySyncMode = 'off' | 'all' | 'channels' | 'ask';

const MODE_KEY = 'yai.dailySync.mode';
const LAST_KEY = 'yai.dailySync.last';
const START_HOUR = 6;
const CHECK_MS = 10 * 60 * 1000;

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
 * refreshes the open playlist (and its guide), or asks first.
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
    }

    /** Starts the daily check once; the rail hands over the open playlist. */
    start(getPlaylist: () => PlaylistMeta | null): void {
        this.getPlaylist = getPlaylist;
        if (this.timer) return;
        setTimeout(() => this.check(), 15_000);
        this.timer = setInterval(() => this.check(), CHECK_MS);
    }

    private check(): void {
        const mode = this.mode();
        if (mode === 'off') return;
        const now = new Date();
        if (now.getHours() < START_HOUR) return;
        const today = now.toDateString();
        if (read(LAST_KEY) === today) return;
        const playlist = this.getPlaylist();
        if (!playlist) return;
        const tools = this.injector.get(PlaylistEpgToolsService);
        const run = () => {
            write(LAST_KEY, today);
            if (tools.canRefreshPlaylist(playlist)) tools.refreshPlaylist(playlist);
            if (mode !== 'channels' && tools.epgUrlsOf(playlist).length > 0) {
                void tools.refreshEpg(playlist);
            }
        };
        if (mode === 'ask') {
            write(LAST_KEY, today);
            this.snackBar
                .open(
                    this.translate.instant('SYNC.DAILY_ASK_TEXT'),
                    this.translate.instant('SYNC.DAILY_ASK_ACTION'),
                    { duration: 20_000 }
                )
                .onAction()
                .subscribe(() => run());
            return;
        }
        run();
    }
}
