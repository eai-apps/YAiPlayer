import {
    setStalkerGuideBackDays,
    StalkerDayEpgService,
    stalkerGuideBackDays,
} from '@iptvnator/portal/stalker/data-access';
import { DatePipe } from '@angular/common';
import {
    ChangeDetectionStrategy,
    Component,
    Injector,
    computed,
    inject,
    signal,
} from '@angular/core';
import { MAT_DIALOG_DATA, MatDialogRef } from '@angular/material/dialog';
import { MatIconModule } from '@angular/material/icon';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import {
    PlaylistEpgToolsService,
    type EpgRefreshTarget,
} from '@iptvnator/playlist/shared/ui';
import { SettingsStore } from '@iptvnator/services';
import type { PlaylistMeta } from '@iptvnator/shared/interfaces';
import { DailySyncMode, DailySyncService } from './daily-sync.service';
import { portalGuideDateKey } from './stalker-sync.service';

export interface WorkspaceSyncDialogData {
    playlist: PlaylistMeta;
    isStalker: boolean;
    /** Stalker only: portal / live playlists / video library. */
    stalkerSync?: (what: 'portal' | 'live' | 'library') => void;
    /** Stalker only: the portal's own guide. */
    stalkerGuide?: () => void;
    deletePlaylist?: () => void;
}

type Screen = 'main' | 'epg' | 'daily';

interface Row {
    icon: string;
    key: string;
    hint?: string;
    value?: string;
    run: () => void;
    danger?: boolean;
}

/**
 * «Синхронизация телеканалов и программы»: the same three steps as the Android
 * player — what to sync, which guide to refresh, and the daily refresh.
 */
@Component({
    selector: 'app-workspace-sync-dialog',
    imports: [MatIconModule, TranslatePipe, DatePipe],
    changeDetection: ChangeDetectionStrategy.OnPush,
    styles: `
        :host {
            display: block;
            min-width: min(560px, 86vw);
            padding: 22px 22px 16px;
            color: #fff;
            border-radius: 24px;
            background: linear-gradient(
                150deg,
                rgba(36, 120, 126, 0.55),
                rgba(10, 30, 38, 0.78)
            );
            backdrop-filter: blur(22px) saturate(1.3);
            border: 1px solid rgba(255, 255, 255, 0.18);
            box-shadow: 0 24px 60px -20px rgba(0, 0, 0, 0.7);
        }
        h2 {
            margin: 0 0 4px;
            font: 700 22px/1.2 Unbounded, Onest, sans-serif;
        }
        .sub {
            font-size: 13px;
            opacity: 0.85;
            margin-bottom: 14px;
        }
        .sub b {
            display: block;
            font-size: 14px;
        }
        .rows {
            display: flex;
            flex-direction: column;
            gap: 4px;
            max-height: 58vh;
            overflow-y: auto;
        }
        button.row {
            display: flex;
            align-items: center;
            gap: 12px;
            width: 100%;
            padding: 11px 14px;
            border: 0;
            border-radius: 14px;
            background: transparent;
            color: inherit;
            font: 600 14px/1.2 Onest, sans-serif;
            text-align: left;
            cursor: pointer;
        }
        button.row:hover,
        button.row:focus-visible {
            outline: none;
            background: linear-gradient(90deg, #14b8a6, #22d3b4);
            color: #04211c;
        }
        button.row.danger mat-icon {
            color: #ff8a80;
        }
        .row small {
            display: block;
            font-weight: 400;
            font-size: 11px;
            opacity: 0.8;
            margin-top: 2px;
        }
        .row .grow {
            flex: 1;
        }
        footer {
            display: flex;
            justify-content: flex-end;
            margin-top: 12px;
        }
        footer button {
            padding: 9px 22px;
            border-radius: 999px;
            border: 1px solid rgba(255, 255, 255, 0.4);
            background: transparent;
            color: #fff;
            font: 600 13px Onest, sans-serif;
            cursor: pointer;
        }
    `,
    template: `
        <h2>{{ title() | translate }}</h2>
        <div class="sub">
            <b>{{ data.playlist.title }}</b>
            @if (data.isStalker && screen() === 'epg') {
                {{ 'SYNC.EPG_DATE' | translate }}:
                {{ (guideDate | date: 'dd.MM.yyyy HH:mm') ?? '—' }}
            } @else if (data.playlist.updateDate) {
                {{ 'SYNC.CHANNELS' | translate }}:
                {{ data.playlist.updateDate | date: 'dd.MM.yyyy HH:mm' }}
            }
        </div>
        <div class="rows">
            @for (row of rows(); track row.key) {
                <button
                    type="button"
                    class="row"
                    [class.danger]="row.danger"
                    (click)="row.run()"
                >
                    <mat-icon aria-hidden="true">{{ row.icon }}</mat-icon>
                    <span class="grow"
                        >{{ row.key | translate }}{{ row.value ?? ''
                        }}@if (row.hint) {
                            <small>{{ row.hint | translate }}</small>
                        }</span
                    >
                </button>
            }
        </div>
        <footer>
            <button type="button" (click)="back()">
                {{ (screen() === 'main' ? 'SYNC.CANCEL' : 'SYNC.BACK') | translate }}
            </button>
        </footer>
    `,
})
export class WorkspaceSyncDialogComponent {
    readonly data = inject<WorkspaceSyncDialogData>(MAT_DIALOG_DATA);
    private readonly ref = inject(MatDialogRef<WorkspaceSyncDialogComponent>);
    private readonly tools = inject(PlaylistEpgToolsService);
    private readonly settings = inject(SettingsStore);
    private readonly daily = inject(DailySyncService);
    private readonly injector = inject(Injector);
    private daysChanged = false;

    constructor() {
        // The Android shell cuts the guide to these days while it downloads it.
        this.ref.afterClosed().subscribe(() => {
            if (this.daysChanged && !this.data.isStalker && 'TvShell' in window)
                void this.tools.refreshEpgFrom(this.data.playlist, 'playlist');
        });
    }

    readonly screen = signal<Screen>('main');
    readonly guideDate =
        Number(
            localStorage.getItem(portalGuideDateKey(this.data.playlist._id))
        ) || null;
    private readonly tick = signal(0);

    readonly title = computed(
        () =>
            ({
                main: 'SYNC.TITLE',
                epg: 'SYNC.EPG_TITLE',
                daily: 'SYNC.DAILY_TITLE',
            })[this.screen()]
    );

    private readonly translate = inject(TranslateService);

    private daysText(days: number): string {
        if (days === -1) {
            return this.translate.instant('SETTINGS.EPG_DAYS_AUTO');
        }
        return days === 0 || days === 21
            ? this.translate.instant('SYNC.GUIDE_ALL')
            : this.translate.instant('SYNC.GUIDE_DAYS', { count: days });
    }

    /** Guide depth rows; each press takes the next value and stays open. */
    private guideRows(): Row[] {
        const row = (
            icon: string,
            key: string,
            values: number[],
            current: number,
            set: (next: number) => void
        ): Row => ({
            icon,
            key,
            value: this.daysText(current),
            run: () => {
                set(values[(values.indexOf(current) + 1) % values.length]);
                this.tick.update((n) => n + 1);
            },
        });
        if (this.data.isStalker) {
            return [
                row(
                    'history',
                    'SYNC.GUIDE_STALKER',
                    [0, 3, 7, 14],
                    stalkerGuideBackDays(),
                    (next) => {
                        setStalkerGuideBackDays(next);
                        this.injector.get(StalkerDayEpgService).clear();
                    }
                ),
            ];
        }
        return [
            row(
                'history',
                'SYNC.GUIDE_BACK',
                [3, 7, 14, -1],
                Number(this.settings.epgDaysBack?.()) || 3,
                (next) => this.saveDays({ epgDaysBack: next })
            ),
            row(
                'update',
                'SYNC.GUIDE_AHEAD',
                [7, 21, 3],
                Number(this.settings.epgDaysAhead?.()) || 7,
                (next) => this.saveDays({ epgDaysAhead: next })
            ),
        ];
    }

    /** The import runs in the main process, which keeps its own copy. */
    private saveDays(patch: {
        epgDaysBack?: number;
        epgDaysAhead?: number;
    }): void {
        void this.settings.updateSettings(patch);
        this.daysChanged = true;
        void window.electron?.updateSettings?.(patch as never);
    }

    readonly rows = computed<Row[]>(() => {
        this.tick();
        const pl = this.data.playlist;
        const close = () => this.ref.close();
        if (this.screen() === 'epg') {
            const fetch = (t: EpgRefreshTarget) => () => {
                void this.tools.refreshEpgFrom(pl, t);
                close();
            };
            return [
                this.data.isStalker
                    ? {
                          icon: 'event_repeat',
                          key: 'SYNC.EPG_PROVIDER',
                          run: () => {
                              this.data.stalkerGuide?.();
                              close();
                          },
                      }
                    : { icon: 'event_repeat', key: 'SYNC.EPG_PLAYLIST', run: fetch('playlist') },
                { icon: 'event_repeat', key: 'SYNC.EPG_RESERVE_1', run: fetch('reserve1') },
                { icon: 'event_repeat', key: 'SYNC.EPG_RESERVE_2', run: fetch('reserve2') },
                {
                    icon: 'event_repeat',
                    key: 'SYNC.EPG_ALL',
                    hint: 'SYNC.EPG_ALL_HINT',
                    run: fetch('all'),
                },
                ...this.guideRows(),
                {
                    icon: 'cloud_sync',
                    key: 'SYNC.EPG_RESERVE_AUTO',
                    value: this.tools.hasReserve(pl) ? ': ✓' : ': ✗',
                    hint: 'SYNC.EPG_RESERVE_AUTO_HINT',
                    run: () => {
                        this.tools.setReserveEnabled(pl, !this.tools.hasReserve(pl));
                        close();
                    },
                },
                {
                    icon: 'delete_sweep',
                    key: 'SYNC.EPG_CLEAR',
                    danger: true,
                    run: () => {
                        void this.tools.clearEpg();
                        close();
                    },
                },
            ];
        }
        if (this.screen() === 'daily') {
            const set = (mode: DailySyncMode) => () => {
                this.daily.setMode(mode);
                close();
            };
            const mode = this.daily.mode();
            const mark = (m: DailySyncMode) => (mode === m ? ' ✓' : '');
            return [
                { icon: 'event_repeat', key: 'SYNC.DAILY_ALL', value: mark('all'), run: set('all') },
                { icon: 'sync', key: 'SYNC.DAILY_CHANNELS', value: mark('channels'), run: set('channels') },
                { icon: 'rocket_launch', key: 'SYNC.DAILY_STARTUP', value: mark('startup'), run: set('startup') },
                { icon: 'notifications_active', key: 'SYNC.DAILY_ASK', value: mark('ask'), run: set('ask') },
                { icon: 'block', key: 'SYNC.DAILY_OFF', value: mark('off'), run: set('off') },
                ...this.guideRows(),
            ];
        }
        const rows: Row[] = [];
        if (this.data.isStalker) {
            const st = (w: 'portal' | 'live' | 'library') => () => {
                this.data.stalkerSync?.(w);
                close();
            };
            rows.push(
                { icon: 'cloud_sync', key: 'SYNC.STALKER_PORTAL', run: st('portal') },
                { icon: 'live_tv', key: 'SYNC.STALKER_LIVE', run: st('live') },
                { icon: 'movie', key: 'SYNC.STALKER_LIBRARY', run: st('library') }
            );
        } else {
            rows.push(
                {
                    icon: 'sync',
                    key: 'SYNC.ALL',
                    run: () => {
                        this.tools.refreshPlaylist(pl);
                        if (this.tools.epgUrlsOf(pl).length > 0) {
                            void this.tools.refreshEpg(pl);
                        }
                        close();
                    },
                },
                {
                    icon: 'tv',
                    key: 'SYNC.CHANNELS_ONLY',
                    run: () => {
                        this.tools.refreshPlaylist(pl);
                        close();
                    },
                },
                {
                    icon: 'event_note',
                    key: 'SYNC.EPG_ONLY',
                    run: () => this.screen.set('epg'),
                },
                {
                    icon: 'cloud_sync',
                    key: 'SYNC.CHANNELS_AND_EPG',
                    hint: 'SYNC.CHANNELS_AND_EPG_HINT',
                    run: () => {
                        void this.tools.reloadAll(pl);
                        close();
                    },
                }
            );
        }
        rows.push({
            icon: 'event_repeat',
            key: 'SYNC.DAILY',
            run: () => this.screen.set('daily'),
        });
        if (this.tools.canClearEpg(pl) && this.data.isStalker) {
            rows.push({
                icon: 'event_note',
                key: 'SYNC.EPG_ONLY',
                run: () => this.screen.set('epg'),
            });
        }
        if (this.data.deletePlaylist) {
            rows.push({
                icon: 'delete',
                key: 'SYNC.DELETE',
                danger: true,
                run: () => {
                    this.data.deletePlaylist?.();
                    close();
                },
            });
        }
        return rows;
    });

    back(): void {
        if (this.screen() === 'main') this.ref.close();
        else this.screen.set('main');
    }
}
