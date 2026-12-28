import {
    ChangeDetectionStrategy,
    Component,
    DestroyRef,
    computed,
    inject,
    input,
    OnInit,
    signal,
} from '@angular/core';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { MatTooltipModule } from '@angular/material/tooltip';
import { Store } from '@ngrx/store';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import { selectEveryPlaylistMeta } from '@iptvnator/m3u-state';
import type { YaiAccountCommand } from '@iptvnator/shared/interfaces';
import { YaiAccountState } from '../account/yai-account-state.service';
import { YaiAccountSyncService } from '../account/yai-account-sync.service';

type Mode = 'login' | 'register' | 'recover';

@Component({
    selector: 'app-settings-account-section',
    templateUrl: './settings-account-section.component.html',
    styleUrl: './settings-account-section.component.scss',
    changeDetection: ChangeDetectionStrategy.OnPush,
    imports: [
        FormsModule,
        TranslateModule,
        MatButtonModule,
        MatIconModule,
        MatProgressSpinnerModule,
        MatTooltipModule,
    ],
})
export class SettingsAccountSectionComponent implements OnInit {
    /** Shorter layout on the add-source dialog. */
    readonly compact = input(false);
    private readonly translate = inject(TranslateService);
    private readonly destroyRef = inject(DestroyRef);
    private readonly store = inject(Store);
    private readonly syncer = inject(YaiAccountSyncService);
    readonly account = inject(YaiAccountState);
    private pollTimer: ReturnType<typeof setInterval> | undefined;

    readonly status = computed(() => this.account.status() ?? { phase: 'signedOut' as const });
    readonly busy = signal(false);
    readonly syncing = signal(false);
    readonly loginName = signal('');
    readonly password = signal('');
    readonly showPassword = signal(false);
    readonly recoveryInput = signal('');
    readonly newPassword = signal('');
    readonly mode = signal<Mode>('login');
    readonly savedRecovery = signal<string | null>(null);
    readonly copied = signal(false);
    readonly message = signal<string | null>(null);
    readonly newProfileName = signal('');
    readonly confirmDelete = signal<string | null>(null);
    readonly confirmLogout = signal(false);
    /** The phone app signs a television in by the code on its screen. */
    readonly canConfirmTv = document.documentElement.classList.contains('navi-phone');
    readonly tvCode = signal('');
    readonly tvConfirmed = signal(false);
    readonly sources = this.store.selectSignal(selectEveryPlaylistMeta);
    readonly linkedSources = computed(() => {
        const map = this.status().sourceProfiles ?? {};
        return this.sources()
            .filter((source) => map[source._id])
            .map((source) => ({ id: source._id, title: source.title || source.filename || '—', profileId: map[source._id] }));
    });

    constructor() {
        this.destroyRef.onDestroy(() => this.stopPoll());
    }

    ngOnInit(): void {
        void this.account.refresh();
    }

    lastSyncText(): string {
        const report = this.status().lastSync;
        if (!report) return this.translate.instant('SETTINGS.ACCOUNT.SYNC_NEVER');
        const time = new Date(report.at).toLocaleString();
        if (!report.ok) {
            return this.translate.instant('SETTINGS.ACCOUNT.SYNC_FAILED', {
                time,
                reason: this.phrase(report.error) ?? report.error ?? '',
            });
        }
        return this.translate.instant('SETTINGS.ACCOUNT.SYNC_OK', { time });
    }

    async submit(): Promise<void> {
        const login = this.loginName().trim();
        const password = this.password();
        const command: YaiAccountCommand =
            this.mode() === 'register'
                ? { cmd: 'register', login, password }
                : this.mode() === 'recover'
                  ? { cmd: 'recover', login, recoveryCode: this.recoveryInput().trim(), newPassword: this.newPassword() }
                  : { cmd: 'login', login, password };
        const next = await this.call(command);
        if (!next) return;
        if (next.recoveryCode) this.savedRecovery.set(next.recoveryCode);
        if (next.phase === 'signedIn') {
            this.password.set('');
            this.newPassword.set('');
            void this.syncNow();
        }
    }

    async unlock(): Promise<void> {
        const next = await this.call({ cmd: 'unlock', recoveryCode: this.recoveryInput().trim() });
        if (next?.phase === 'signedIn') void this.syncNow();
    }

    async pair(): Promise<void> {
        const next = await this.call({ cmd: 'pairStart' });
        if (next?.phase === 'pairing') this.startPoll();
    }

    async confirmTv(): Promise<void> {
        const code = this.tvCode().trim().toUpperCase();
        if (!code) return;
        this.tvConfirmed.set(false);
        const next = await this.call({ cmd: 'confirmPair', code } as YaiAccountCommand);
        if (!next || next.error) return;
        this.tvCode.set('');
        this.tvConfirmed.set(true);
    }

    async cancelPair(): Promise<void> {
        this.stopPoll();
        await this.call({ cmd: 'pairCancel' });
    }

    async logout(): Promise<void> {
        if (!this.confirmLogout()) {
            this.confirmLogout.set(true);
            return;
        }
        this.confirmLogout.set(false);
        await this.call({ cmd: 'logout' });
        this.savedRecovery.set(null);
    }

    async syncNow(): Promise<void> {
        this.syncing.set(true);
        try {
            await this.syncer.syncNow();
        } finally {
            this.syncing.set(false);
        }
    }

    async reloadAll(): Promise<void> {
        this.syncing.set(true);
        try {
            await this.syncer.reloadAll();
        } finally {
            this.syncing.set(false);
        }
    }

    async chooseProfile(profileId: string): Promise<void> {
        if (profileId === this.account.activeProfileId()) return;
        await this.call({ cmd: 'setActiveProfile', profileId });
        this.syncer.profileChanged();
    }

    async toggleShare(profileId: string, share: boolean): Promise<void> {
        await this.call({ cmd: 'setShareSources', profileId, share });
    }

    async createProfile(): Promise<void> {
        const name = this.newProfileName().trim();
        if (!name) return;
        const next = await this.call({ cmd: 'createProfile', name });
        if (next && !next.error) this.newProfileName.set('');
    }

    async deleteProfile(profileId: string): Promise<void> {
        if (this.confirmDelete() !== profileId) {
            this.confirmDelete.set(profileId);
            return;
        }
        this.confirmDelete.set(null);
        const next = await this.call({ cmd: 'deleteProfile', profileId });
        if (next && !next.error) void this.syncNow();
    }

    async moveSource(localId: string, profileId: string): Promise<void> {
        const next = await this.call({ cmd: 'moveSource', localId, profileId });
        if (next && !next.error) void this.syncNow();
    }

    async copyRecovery(code: string): Promise<void> {
        try {
            await navigator.clipboard.writeText(code);
            this.copied.set(true);
        } catch {
            this.copied.set(false);
        }
    }

    dismissRecovery(): void {
        this.savedRecovery.set(null);
        this.copied.set(false);
    }

    setMode(mode: Mode): void {
        this.mode.set(mode);
        this.message.set(null);
    }

    profileName(profileId: string): string {
        return this.account.profiles().find((profile) => profile.id === profileId)?.name ?? '';
    }

    private startPoll(): void {
        this.stopPoll();
        this.pollTimer = setInterval(() => void this.pollOnce(), 3000);
    }

    private stopPoll(): void {
        if (this.pollTimer) clearInterval(this.pollTimer);
        this.pollTimer = undefined;
    }

    private async pollOnce(): Promise<void> {
        const next = await this.account.run({ cmd: 'pairPoll' }).catch(() => null);
        if (!next) return;
        if (next.phase !== 'pairing') {
            this.stopPoll();
            this.message.set(this.phrase(next.error?.code));
            if (next.phase === 'signedIn') void this.syncNow();
        }
    }

    private phrase(code: string | undefined): string | null {
        if (!code) return null;
        const key = `SETTINGS.ACCOUNT.ERR.${code}`;
        const text = this.translate.instant(key);
        return text === key ? this.translate.instant('SETTINGS.ACCOUNT.ERR.generic') : text;
    }

    private async call(command: YaiAccountCommand) {
        if (!this.account.available) {
            this.message.set(this.translate.instant('SETTINGS.ACCOUNT.ERR.network'));
            return null;
        }
        this.busy.set(true);
        this.message.set(null);
        try {
            const next = await this.account.run(command);
            this.message.set(this.phrase(next?.error?.code));
            return next;
        } catch {
            this.message.set(this.translate.instant('SETTINGS.ACCOUNT.ERR.network'));
            return null;
        } finally {
            this.busy.set(false);
        }
    }
}
