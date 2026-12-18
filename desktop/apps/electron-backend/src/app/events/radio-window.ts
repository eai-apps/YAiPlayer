import { BrowserWindow, ipcMain, shell } from 'electron';
import { journal } from '../services/error-journal';

/**
 * YAiPlayer Radio: the same radio as the site and the Android player (tiles,
 * covers, equalizer, categories, filters, favorites with the site account),
 * opened in its own window. Its page keeps its own storage, apart from the
 * player's, so the radio account stays signed in between runs.
 */
const RADIO_URL = 'https://yaiplay-radio.pages.dev/';
const RADIO_ORIGIN = new URL(RADIO_URL).origin;

let radioWindow: BrowserWindow | null = null;

export function openRadioWindow(parent?: BrowserWindow | null): void {
    if (radioWindow && !radioWindow.isDestroyed()) {
        if (radioWindow.isMinimized()) radioWindow.restore();
        radioWindow.focus();
        return;
    }
    const window = new BrowserWindow({
        width: 1180,
        height: 780,
        minWidth: 640,
        minHeight: 520,
        title: 'YAiPlayer Радио',
        backgroundColor: '#040E0B',
        autoHideMenuBar: true,
        ...(parent && !parent.isDestroyed() ? { icon: undefined } : {}),
        webPreferences: {
            partition: 'persist:yai-radio',
            contextIsolation: true,
            nodeIntegration: false,
            sandbox: true,
            autoplayPolicy: 'no-user-gesture-required',
        },
    });
    radioWindow = window;
    window.setMenu(null);
    window.on('closed', () => {
        if (radioWindow === window) radioWindow = null;
    });
    // Only the radio's own pages open here; anything else goes to the browser.
    window.webContents.setWindowOpenHandler(({ url }) => {
        try {
            if (/^https?:$/.test(new URL(url).protocol)) {
                void shell.openExternal(url);
            }
        } catch {
            // ignore malformed addresses
        }
        return { action: 'deny' };
    });
    window.webContents.on('will-navigate', (event, url) => {
        try {
            if (new URL(url).origin !== RADIO_ORIGIN) {
                event.preventDefault();
                void shell.openExternal(url);
            }
        } catch {
            event.preventDefault();
        }
    });
    window.webContents.on('did-fail-load', (_event, code, description) => {
        if (code !== -3) {
            journal('warn', 'radio', { code, description });
        }
    });
    void window.loadURL(RADIO_URL);
}

export function registerRadioWindow(): void {
    ipcMain.handle('YAI_RADIO_OPEN', (event) => {
        openRadioWindow(BrowserWindow.fromWebContents(event.sender));
        return { opened: true };
    });
}
