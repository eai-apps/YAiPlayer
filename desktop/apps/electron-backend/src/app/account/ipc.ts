import { app, ipcMain, type IpcMain } from 'electron';
import { appendFileSync, mkdirSync, renameSync, statSync } from 'node:fs';
import { join } from 'node:path';
import * as QRCode from 'qrcode';
import { createAccountApi } from './client';
import { AccountService } from './service';
import { electronSecretBox, fileSessionPort, SessionStore } from './session';

export const YAI_ACCOUNT = 'YAI_ACCOUNT';

let service: AccountService | undefined;

/** account.log in the app data folder: counts and codes only, never secrets. */
function accountLog(line: string): void {
    try {
        // Next to the error journal, so every log is in one folder (logs/).
        const dir = join(app.getPath('userData'), 'logs');
        mkdirSync(dir, { recursive: true });
        const file = join(dir, 'account.log');
        try {
            if (statSync(file).size > 512 * 1024) renameSync(file, `${file}.1`);
        } catch {
            /* no log yet */
        }
        appendFileSync(file, `${new Date().toISOString()} ${line}\n`);
    } catch {
        /* logging never breaks the account */
    }
}

export function accountService(): AccountService {
    if (!service) {
        const store = new SessionStore(
            electronSecretBox(),
            fileSessionPort(join(app.getPath('userData'), 'yai-account.json'))
        );
        // Developer runs only (never a packaged build): a local yai-cloud server.
        const devBase = !app.isPackaged ? process.env['YAI_ACCOUNT_API']?.trim() : undefined;
        service = new AccountService(
            devBase ? createAccountApi(devBase) : createAccountApi(),
            store,
            (text) => QRCode.toDataURL(text),
            () => Date.now(),
            accountLog
        );
    }
    return service;
}

export function registerYaiAccount(ipc: Pick<IpcMain, 'handle'> = ipcMain): void {
    ipc.handle(YAI_ACCOUNT, (_event, command: { cmd?: string } & Record<string, unknown>) => {
        const account = accountService();
        switch (command?.cmd) {
            case 'status':
                return account.status();
            case 'register':
                return account.register(String(command.login ?? ''), String(command.password ?? ''));
            case 'login':
                return account.login(String(command.login ?? ''), String(command.password ?? ''));
            case 'recover':
                return account.recover(
                    String(command.login ?? ''),
                    String(command.recoveryCode ?? ''),
                    String(command.newPassword ?? '')
                );
            case 'unlock':
                return account.unlock(String(command.recoveryCode ?? ''));
            case 'logout':
                return account.logout();
            case 'pairStart':
                return account.pairStart();
            case 'pairPoll':
                return account.pairPoll();
            case 'pairCancel':
                return account.pairCancel();
            case 'sync':
                return account.sync(command.snapshot as never);
            case 'setActiveProfile':
                return account.setActiveProfile(String(command.profileId ?? ''));
            case 'setShareSources':
                return account.setShareSources(
                    String(command.profileId ?? ''),
                    command.share === true
                );
            case 'createProfile':
                return account.createProfile(String(command.name ?? ''));
            case 'deleteProfile':
                return account.deleteProfile(String(command.profileId ?? ''));
            case 'moveSource':
                return account.moveSource(
                    String(command.localId ?? ''),
                    String(command.profileId ?? '')
                );
            case 'resetSync':
                return account.resetSync();
            case 'log':
                accountLog(`app: ${String(command.line ?? '').slice(0, 300)}`);
                return { ok: true };
            case 'report': {
                // Loaded on use: it reaches the database, which tests do not have.
                const { databaseReportPorts } =
                    require('./source-catalogue') as typeof import('./source-catalogue');
                return account.report(
                    command.stats as never,
                    databaseReportPorts(app.getPath('userData'))
                );
            }
            case 'ack':
                return account.ack({
                    cursor: typeof command.cursor === 'number' ? command.cursor : undefined,
                    sourceLinks: command.sourceLinks as never,
                    profileLinks: command.profileLinks as never,
                });
            default:
                return { error: { code: 'bad_request' } };
        }
    });
}
