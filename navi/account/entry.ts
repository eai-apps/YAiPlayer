/**
 * The YAiPlayer account inside the Android shell. The engine itself (sign-in,
 * QR, profiles, encryption, sync) is the desktop one, bundled from
 * desktop/apps/electron-backend/src/app/account: one protocol, one set of tests.
 * Only three things differ here: requests go through the native client (relay
 * pins are checked in the TLS handshake), the session lives in the page
 * storage, and the device kind is `tv` or `phone`.
 */
import * as QRCode from 'qrcode';
import { AccountApi } from '../../desktop/apps/electron-backend/src/app/account/client';
import { AccountService } from '../../desktop/apps/electron-backend/src/app/account/service';
import { SessionStore } from '../../desktop/apps/electron-backend/src/app/account/session';

const SESSION_KEY = 'yai.navi.session.v2';
const LOG_KEY = 'yai.navi.account.log';
const LOG_LINES = 200;
/** Longer than the native client needs to try the direct address and three relays. */
const BRIDGE_TIMEOUT_MS = 90_000;

interface NativeReply {
    ok?: boolean;
    status?: number;
    body?: string;
    error?: string;
}

const page = window as unknown as Record<string, any>;

function log(line: string): void {
    try {
        const lines = (localStorage.getItem(LOG_KEY) ?? '').split('\n').filter(Boolean);
        lines.push(`${new Date().toISOString()} ${line}`);
        localStorage.setItem(LOG_KEY, lines.slice(-LOG_LINES).join('\n'));
    } catch {
        /* logging never breaks the account */
    }
}

/** Keys are strings: Android answers with the id it read from JSON as text. */
const waiting = new Map<string, (reply: NativeReply) => void>();
let sequence = 0;

page['__naviHttpDone'] = (id: unknown, reply: NativeReply) => {
    const key = String(id);
    const done = waiting.get(key);
    waiting.delete(key);
    done?.(reply);
};

function native(message: Record<string, unknown>): Promise<NativeReply> {
    return new Promise((resolve, reject) => {
        const port = page['NaviHttp'];
        if (typeof port?.postMessage !== 'function') {
            log('request failed: no native client');
            reject(new Error('no native client'));
            return;
        }
        const id = `a${++sequence}`;
        const timer = setTimeout(() => {
            waiting.delete(id);
            log('request failed: timeout');
            reject(new Error('timeout'));
        }, BRIDGE_TIMEOUT_MS);
        waiting.set(id, (reply) => {
            clearTimeout(timer);
            resolve(reply);
        });
        port.postMessage(JSON.stringify({ id, op: 'http', ...message }));
    });
}

const http = {
    async request(
        path: string,
        init: { method?: string; headers?: Record<string, string>; body?: unknown }
    ) {
        const reply = await native({
            method: init.method ?? 'GET',
            path,
            client: init.headers?.['X-YAi-Client'] ?? '',
            authorization: init.headers?.['authorization'] ?? '',
            body: init.body === undefined ? undefined : JSON.stringify(init.body),
        });
        if (reply?.ok !== true) {
            log(`request ${path.split('?')[0]} failed: ${reply?.error ?? 'unknown'}`);
            throw new Error(reply?.error ?? 'network');
        }
        return { status: reply.status ?? 0, body: reply.body ?? '' };
    },
};

const kind = page['__NAVI_DEVICE_KIND__'] === 'tv' ? 'tv' : 'phone';
const version = page['__NAVI_VERSION__'] || '0';
const box = { encrypt: async (plain: string) => plain, decrypt: async (stored: string) => stored };
const service = new AccountService(
    new AccountApi(
        http as never,
        'https://shell.invalid',
        { name: kind === 'tv' ? 'YAiPlayer Navi (TV)' : 'YAiPlayer Navi (Phone)', kind } as never,
        `yai/navi/${version}`
    ),
    new SessionStore(box, {
        read: async () => localStorage.getItem(SESSION_KEY),
        write: async (text) => localStorage.setItem(SESSION_KEY, text),
    }),
    (text) => QRCode.toDataURL(text, { margin: 1, width: 360 }),
    () => Date.now(),
    log
);

const text = (value: unknown) => String(value ?? '');

page['yaiShellAccount'] = async (command: Record<string, any>) => {
    switch (command?.['cmd']) {
        case 'status':
            return service.status();
        case 'register':
            return service.register(text(command['login']), text(command['password']));
        case 'login':
            return service.login(text(command['login']), text(command['password']));
        case 'recover':
            return service.recover(
                text(command['login']),
                text(command['recoveryCode']),
                text(command['newPassword'])
            );
        case 'unlock':
            return service.unlock(text(command['recoveryCode']));
        case 'logout':
            return service.logout();
        case 'pairStart':
            return service.pairStart();
        case 'pairPoll':
            return service.pairPoll();
        case 'pairCancel':
            return service.pairCancel();
        case 'confirmPair':
            return service.confirmPair(text(command['code']));
        case 'sync':
            return service.sync(command['snapshot']);
        case 'setActiveProfile':
            return service.setActiveProfile(text(command['profileId']));
        case 'setShareSources':
            return service.setShareSources(text(command['profileId']), command['share'] === true);
        case 'createProfile':
            return service.createProfile(text(command['name']));
        case 'deleteProfile':
            return service.deleteProfile(text(command['profileId']));
        case 'moveSource':
            return service.moveSource(text(command['localId']), text(command['profileId']));
        case 'resetSync':
            return service.resetSync();
        case 'log':
            log(`app: ${text(command['line']).slice(0, 300)}`);
            return { ok: true };
        case 'ack':
            return service.ack({
                cursor: typeof command['cursor'] === 'number' ? command['cursor'] : undefined,
                sourceLinks: command['sourceLinks'],
                profileLinks: command['profileLinks'],
                settingsRevs: command['settingsRevs'],
            });
        default:
            return { error: { code: 'bad_request' } };
    }
};
page['__naviAccountLog'] = () => localStorage.getItem(LOG_KEY) ?? '';
try {
    // The first Navi builds kept a session of another format here; it never worked.
    localStorage.removeItem('yai.navi.session');
} catch {
    /* storage is unavailable */
}
