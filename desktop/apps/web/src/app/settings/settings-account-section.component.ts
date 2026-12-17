import {
    ChangeDetectionStrategy,
    Component,
    DestroyRef,
    inject,
    input,
    OnInit,
    signal,
} from '@angular/core';
import { FormsModule } from '@angular/forms';
import { TranslateModule, TranslateService } from '@ngx-translate/core';
import type { YaiAccountResult } from '@iptvnator/shared/interfaces';

@Component({
    selector: 'app-settings-account-section',
    templateUrl: './settings-account-section.component.html',
    styleUrl: './settings-account-section.component.scss',
    changeDetection: ChangeDetectionStrategy.OnPush,
    imports: [FormsModule, TranslateModule],
})
export class SettingsAccountSectionComponent implements OnInit {
    /** Shorter layout on the add-source dialog. */
    readonly compact = input(false);
    private readonly translate = inject(TranslateService);
    private readonly destroyRef = inject(DestroyRef);
    private pollTimer: ReturnType<typeof setInterval> | undefined;

    readonly status = signal<YaiAccountResult>({ phase: 'signedOut' });
    readonly busy = signal(false);
    readonly loginName = signal('');
    readonly password = signal('');
    readonly recoveryInput = signal('');
    readonly newPassword = signal('');
    readonly mode = signal<'login' | 'register' | 'recover'>('login');
    readonly savedRecovery = signal<string | null>(null);
    readonly message = signal<string | null>(null);

    constructor() {
        this.destroyRef.onDestroy(() => this.stopPoll());
    }

    ngOnInit(): void {
        void this.refresh();
    }

    async refresh(): Promise<void> {
        const next = await this.call({ cmd: 'status' });
        if (next) this.status.set(next);
    }

    async submit(): Promise<void> {
        this.busy.set(true);
        this.message.set(null);
        const login = this.loginName().trim();
        const password = this.password();
        const command =
            this.mode() === 'register'
                ? { cmd: 'register' as const, login, password }
                : this.mode() === 'recover'
                  ? {
                        cmd: 'recover' as const,
                        login,
                        recoveryCode: this.recoveryInput(),
                        newPassword: this.newPassword() || password,
                    }
                  : { cmd: 'login' as const, login, password };
        const next = await this.call(command);
        this.busy.set(false);
        if (!next) return;
        this.status.set(next);
        if (next.recoveryCode) this.savedRecovery.set(next.recoveryCode);
        this.message.set(this.phrase(next.error?.code));
    }

    async unlock(): Promise<void> {
        this.busy.set(true);
        const next = await this.call({
            cmd: 'unlock',
            recoveryCode: this.recoveryInput(),
        });
        this.busy.set(false);
        if (!next) return;
        this.status.set(next);
        this.message.set(this.phrase(next.error?.code));
    }

    async pair(): Promise<void> {
        this.busy.set(true);
        const next = await this.call({ cmd: 'pairStart' });
        this.busy.set(false);
        if (!next) return;
        this.status.set(next);
        this.message.set(this.phrase(next.error?.code));
        if (next.phase === 'pairing') this.startPoll();
    }

    async cancelPair(): Promise<void> {
        this.stopPoll();
        const next = await this.call({ cmd: 'pairCancel' });
        if (next) this.status.set(next);
    }

    async logout(): Promise<void> {
        this.busy.set(true);
        const next = await this.call({ cmd: 'logout' });
        this.busy.set(false);
        this.savedRecovery.set(null);
        if (next) this.status.set(next);
    }

    dismissRecovery(): void {
        this.savedRecovery.set(null);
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
        const next = await this.call({ cmd: 'pairPoll' });
        if (!next) return;
        this.status.set(next);
        if (next.phase !== 'pairing') {
            this.stopPoll();
            this.message.set(this.phrase(next.error?.code));
        }
    }

    private phrase(code: string | undefined): string | null {
        if (!code) return null;
        const key = `SETTINGS.ACCOUNT.ERR.${code}`;
        const text = this.translate.instant(key);
        return text === key
            ? this.translate.instant('SETTINGS.ACCOUNT.ERR.generic')
            : text;
    }

    private async call(
        command: Parameters<Window['electron']['yaiAccount']>[0]
    ): Promise<YaiAccountResult | null> {
        if (typeof window.electron?.yaiAccount !== 'function') {
            this.message.set(this.translate.instant('SETTINGS.ACCOUNT.ERR.network'));
            return null;
        }
        try {
            return await window.electron.yaiAccount(command);
        } catch {
            this.message.set(this.translate.instant('SETTINGS.ACCOUNT.ERR.network'));
            return null;
        }
    }
}
