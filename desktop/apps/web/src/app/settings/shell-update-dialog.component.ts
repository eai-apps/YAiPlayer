import {
    ChangeDetectionStrategy,
    Component,
    computed,
    inject,
    signal,
} from '@angular/core';
import {
    MAT_DIALOG_DATA,
    MatDialog,
    MatDialogRef,
} from '@angular/material/dialog';
import { MatIconModule } from '@angular/material/icon';
import {
    downloadShellUpdate,
    ownShellNotes,
    shellUpdateNotes,
    shellUpdateStatus,
    type ShellUpdateNotes,
} from '@iptvnator/services';
import { TranslatePipe } from '@ngx-translate/core';

interface ShellUpdateDialogData {
    currentVersion: string;
    /** «Что нового» of the installed version instead of the offered one. */
    installed?: boolean;
}

/** Android shell: the offered version with its notes, the download and its progress. */
@Component({
    selector: 'app-shell-update-dialog',
    imports: [MatIconModule, TranslatePipe],
    changeDetection: ChangeDetectionStrategy.OnPush,
    styles: `
        :host {
            display: flex;
            flex-direction: column;
            max-height: min(82vh, 640px);
            padding: 22px 20px 18px;
            border-radius: 24px;
            color: #f2f7f5;
            background: linear-gradient(160deg, #17332d, #0b1714 62%, #0d211d);
            border: 1px solid rgba(82, 219, 200, 0.35);
            box-shadow: 0 24px 60px rgba(0, 0, 0, 0.6), 0 0 34px rgba(82, 219, 200, 0.18);
        }
        header { display: flex; align-items: center; gap: 14px; }
        header img { width: 52px; height: 52px; border-radius: 14px; }
        h2 { margin: 0; font: 700 18px/1.25 Unbounded, Onest, sans-serif; }
        header small { display: block; margin-top: 4px; font-size: 13px; opacity: 0.75; }
        .notes { flex: 1 1 auto; min-height: 0; margin: 16px 0 4px; overflow-y: auto; }
        h3 { margin: 12px 0 6px; font: 700 13px/1.3 Onest, sans-serif; color: #7ff5e4; }
        ul { margin: 0; padding: 0 0 0 18px; }
        li { margin: 0 0 7px; font-size: 14px; line-height: 1.4; }
        .state { display: flex; align-items: center; gap: 10px; margin: 10px 0 0; font-size: 13px; }
        progress { flex: 1; height: 8px; accent-color: #52dbc8; }
        .error { color: #ffb4a9; }
        footer { display: flex; justify-content: flex-end; gap: 10px; margin-top: 16px; }
        footer button {
            min-height: 46px; padding: 0 22px; border-radius: 16px;
            border: 1px solid rgba(255, 255, 255, 0.28); background: transparent;
            color: inherit; font: 600 14px Onest, sans-serif; cursor: pointer;
        }
        footer .main { border: 0; color: #04211c; background: linear-gradient(120deg, #7ff5e4, #35c9b4); }
        footer button:disabled { opacity: 0.5; }
    `,
    template: `
        <header>
            <img src="assets/icons/android-chrome-192x192.png" alt="" />
            <div>
                <h2>{{ (data.installed ? 'NAVI.UPDATE_OWN' : 'NAVI.UPDATE_TITLE') | translate: { version: version() } }}</h2>
                @if (!data.installed) {
                    <small>{{ 'NAVI.UPDATE_NOW' | translate: { version: data.currentVersion } }}</small>
                }
            </div>
        </header>
        <div class="notes" data-test-id="shell-update-notes" tabindex="-1">
            @for (group of groups(); track group.key) {
                <h3>{{ group.key | translate }}</h3>
                <ul>
                    @for (line of group.lines; track line) {
                        <li>{{ line }}</li>
                    }
                </ul>
            }
        </div>
        @if (!data.installed) {
            @if (status()?.status === 'downloading') {
                <div class="state">
                    <progress max="100" [value]="percent()"></progress>{{ percent() }}%
                </div>
            } @else if (status()?.status === 'downloaded') {
                <div class="state">{{ 'NAVI.UPDATE_INSTALLING' | translate }}</div>
            } @else if (status()?.error; as error) {
                <div class="state error">{{ error }}</div>
            }
        }
        <footer>
            <button type="button" data-test-id="shell-update-later" (click)="ref.close()">
                {{ (data.installed ? 'CLOSE' : 'NAVI.UPDATE_LATER') | translate }}
            </button>
            @if (!data.installed) {
                <button type="button" class="main" data-test-id="shell-update-install" [disabled]="busy()" (click)="install()">
                    {{ 'NAVI.UPDATE_ACTION' | translate }}
                </button>
            }
        </footer>
    `,
})
export class ShellUpdateDialogComponent {
    readonly data = inject<ShellUpdateDialogData>(MAT_DIALOG_DATA);
    readonly ref = inject(MatDialogRef<ShellUpdateDialogComponent>);
    private readonly own = signal<ShellUpdateNotes | null>(null);
    readonly status = computed(() => shellUpdateStatus(this.data.currentVersion));
    readonly percent = computed(() =>
        Math.round(this.status()?.progress?.percent ?? 0)
    );
    readonly busy = computed(() => this.status()?.status === 'downloading');
    readonly version = computed(() =>
        this.data.installed
            ? this.data.currentVersion
            : (this.status()?.latestVersion ?? '')
    );
    readonly groups = computed(() => {
        const notes = this.data.installed ? this.own() : shellUpdateNotes();
        return [
            { key: 'NAVI.UPDATE_ADDED', lines: notes?.added ?? [] },
            { key: 'NAVI.UPDATE_CHANGED', lines: notes?.changed ?? [] },
            { key: 'NAVI.UPDATE_FIXED', lines: notes?.fixed ?? [] },
        ].filter((group) => group.lines.length > 0);
    });

    constructor() {
        if (this.data.installed) void ownShellNotes().then((notes) => this.own.set(notes));
    }

    install(): void {
        downloadShellUpdate();
    }

    static open(dialog: MatDialog, data: ShellUpdateDialogData): void {
        if (dialog.openDialogs.some((open) => open.componentInstance instanceof ShellUpdateDialogComponent)) return;
        dialog.open(ShellUpdateDialogComponent, {
            data,
            autoFocus: data.installed
                ? '[data-test-id=shell-update-later]'
                : '[data-test-id=shell-update-install]',
            width: 'min(560px, 94vw)',
            maxWidth: '94vw',
            panelClass: 'yai-glass-dialog',
            backdropClass: 'yai-glass-backdrop',
        });
    }
}
