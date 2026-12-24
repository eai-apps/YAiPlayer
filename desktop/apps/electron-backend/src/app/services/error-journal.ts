import { app, ipcMain, shell, type BrowserWindow } from 'electron';
import { appendFileSync, mkdirSync, renameSync, statSync } from 'node:fs';
import { join } from 'node:path';
import { redactSensitiveData } from '@iptvnator/shared/logging';

/**
 * YAiPlayer error journal (Windows and Mac): one text file in the app's data
 * folder, `logs/yaiplayer-errors.log`, rotated at 2 MB (one previous file is
 * kept). It collects main-process warnings and errors, renderer console
 * warnings and errors, crashes of the window and of helper processes and uncaught
 * exceptions, so a problem can be read back later.
 * Every line goes through the shared redaction (no tokens, passwords or
 * credentials in URLs).
 */
const MAX_BYTES = 2 * 1024 * 1024;
let journalPath: string | null = null;
let installed = false;

export function errorJournalPath(): string {
    journalPath ??= join(app.getPath('userData'), 'logs', 'yaiplayer-errors.log');
    return journalPath;
}

function text(value: unknown): string {
    if (value instanceof Error) {
        return `${value.name}: ${value.message}${value.stack ? `\n${value.stack}` : ''}`;
    }
    if (typeof value === 'string') return value;
    try {
        return JSON.stringify(value);
    } catch {
        return String(value);
    }
}

export function journal(level: string, scope: string, ...parts: unknown[]): void {
    try {
        const path = errorJournalPath();
        mkdirSync(join(path, '..'), { recursive: true });
        try {
            if (statSync(path).size > MAX_BYTES) renameSync(path, `${path}.1`);
        } catch {
            // no file yet
        }
        const body = parts
            .map((part) => text(redactSensitiveData(part)))
            .join(' ')
            .slice(0, 8000);
        appendFileSync(
            path,
            `${new Date().toISOString()} [${level}] [${scope}] ${body}\n`
        );
    } catch {
        // The journal never breaks the app.
    }
}

/** Main process: console warnings/errors, uncaught errors, helper crashes. */
export function installErrorJournal(): void {
    if (installed) return;
    installed = true;
    const original = { warn: console.warn, error: console.error };
    console.warn = (...args: unknown[]) => {
        journal('warn', 'main', ...args);
        original.warn(...args);
    };
    console.error = (...args: unknown[]) => {
        journal('error', 'main', ...args);
        original.error(...args);
    };
    process.on('uncaughtExceptionMonitor', (error) =>
        journal('fatal', 'main', error)
    );
    process.on('unhandledRejection', (reason) =>
        journal('error', 'main/unhandled-rejection', reason)
    );
    app.on('child-process-gone', (_event, details) =>
        journal('error', 'process-gone', details)
    );
    journal(
        'info',
        'start',
        `YAiPlayer ${app.getVersion()} ${process.platform}-${process.arch} electron ${process.versions.electron}`
    );
    ipcMain.handle('YAI_ERROR_JOURNAL', (_event, command: unknown) => {
        const cmd = command as { action?: string; level?: string; scope?: string; message?: unknown };
        if (cmd?.action === 'open') {
            shell.showItemInFolder(errorJournalPath());
            return { path: errorJournalPath() };
        }
        if (cmd?.action === 'write') {
            journal(
                String(cmd.level ?? 'error').slice(0, 10),
                `renderer/${String(cmd.scope ?? 'app').slice(0, 40)}`,
                cmd.message
            );
        }
        return { path: errorJournalPath() };
    });
}

/** Renderer: its console warnings/errors, crashes and failed loads. */
export function attachErrorJournal(window: BrowserWindow): void {
    const contents = window.webContents;
    contents.on('console-message', (...args: unknown[]) => {
        const event = args[0] as {
            level?: string | number;
            message?: string;
            sourceId?: string;
            lineNumber?: number;
        };
        const level = event?.level ?? args[1];
        const message = event?.message ?? args[2];
        const isError = level === 'error' || level === 3;
        const isWarning = level === 'warning' || level === 2;
        if (!isError && !isWarning) return;
        journal(isError ? 'error' : 'warn', 'renderer', message);
    });
    contents.on('render-process-gone', (_event, details) =>
        journal('fatal', 'renderer-gone', details)
    );
    contents.on('unresponsive', () => journal('warn', 'window', 'unresponsive'));
}
