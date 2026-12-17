import { app, ipcMain, type IpcMain } from 'electron';
import { join } from 'node:path';
import { createAccountApi } from './client';
import { AccountService } from './service';
import { electronSecretBox, fileSessionPort, SessionStore } from './session';

export const YAI_ACCOUNT = 'YAI_ACCOUNT';

let service: AccountService | undefined;

export function accountService(): AccountService {
    if (!service) {
        const store = new SessionStore(
            electronSecretBox(),
            fileSessionPort(join(app.getPath('userData'), 'yai-account.json'))
        );
        service = new AccountService(createAccountApi(), store, async (text) => {
            const qr = await import('qrcode');
            return qr.toDataURL(text);
        });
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
