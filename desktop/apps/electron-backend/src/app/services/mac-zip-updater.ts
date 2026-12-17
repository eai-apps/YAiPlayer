import { EventEmitter } from 'node:events';
import { createHash } from 'node:crypto';
import { createReadStream, mkdirSync, writeFileSync } from 'node:fs';
import { spawn } from 'node:child_process';
import { dirname, join } from 'node:path';
import { compareAppVersions, YAI_DESKTOP_UPDATE_FEED_URL } from '@iptvnator/shared/interfaces';

export interface MacUpdateFile {
    url: string;
    sha512: string;
    size?: number;
}

export interface MacUpdateManifest {
    version: string;
    releaseDate?: string;
    files: MacUpdateFile[];
}

/**
 * The slice of `latest-mac.yml` electron-builder writes. A full YAML parser
 * is unnecessary: the file is a short list of `url` / `sha512` / `size`.
 */
export function parseMacUpdateManifest(source: string): MacUpdateManifest {
    const files: MacUpdateFile[] = [];
    let version = '';
    let releaseDate: string | undefined;
    let current: Partial<MacUpdateFile> | null = null;

    const flush = () => {
        if (
            current?.url &&
            current.sha512 &&
            !files.some((file) => file.url === current?.url)
        ) {
            files.push({
                url: current.url,
                sha512: current.sha512,
                size: current.size,
            });
        }
        current = null;
    };

    for (const rawLine of source.split(/\r?\n/)) {
        if (!rawLine.trim() || rawLine.trim().startsWith('#')) continue;
        const indent = rawLine.match(/^ */)?.[0].length ?? 0;
        const line = rawLine.trim();
        if (line.startsWith('- ')) {
            flush();
            current = {};
            const inline = line.slice(2);
            if (inline.startsWith('url:')) {
                current.url = unquote(inline.slice(4).trim());
            }
            continue;
        }
        if (indent === 0 && current) flush();
        const separator = line.indexOf(':');
        if (separator === -1) continue;
        const key = line.slice(0, separator).trim();
        const value = unquote(line.slice(separator + 1).trim());
        if (key === 'version' && !version) version = value;
        else if (key === 'releaseDate') releaseDate = value;
        else if (current && key === 'url') current.url = value;
        else if (current && key === 'sha512') current.sha512 = value;
        else if (current && key === 'size') current.size = Number(value);
        else if (!current && key === 'path') current = { url: value };
        else if (!current && key === 'sha512') current = { sha512: value };
    }
    flush();

    return { version, releaseDate, files };
}

function unquote(value: string): string {
    if (
        (value.startsWith('"') && value.endsWith('"')) ||
        (value.startsWith("'") && value.endsWith("'"))
    ) {
        return value.slice(1, -1);
    }
    return value;
}

export function pickMacUpdateFile(
    manifest: MacUpdateManifest,
    arch: string
): MacUpdateFile | null {
    const needle = arch === 'arm64' ? 'arm64' : 'x64';
    // No fallback to the other architecture: a wrong build would not update.
    return manifest.files.find((file) => file.url.includes(needle)) ?? null;
}

export function sha512Base64(filePath: string): Promise<string> {
    return new Promise((resolve, reject) => {
        const hash = createHash('sha512');
        createReadStream(filePath)
            .on('data', (chunk) => hash.update(chunk))
            .on('error', reject)
            .on('end', () => resolve(hash.digest('base64')));
    });
}

export interface MacZipUpdaterHooks {
    currentVersion: string;
    arch?: string;
    feedUrl?: string;
    downloadDirectory?: string;
    fetchText?: (url: string) => Promise<string>;
    downloadFile?: (
        url: string,
        destination: string,
        onProgress: (loaded: number, total: number) => void
    ) => Promise<void>;
    hashFile?: (filePath: string) => Promise<string>;
    appBundlePath?: string;
    pid?: number;
    writeScript?: (path: string, body: string) => void;
    launchScript?: (scriptPath: string, args: string[]) => void;
    quit?: () => void;
}

/**
 * macOS has no Apple signature, and electron-updater installs through
 * Squirrel.Mac, which rejects an ad-hoc signature. This updater downloads
 * the zip from the permanent feed, checks sha512, and after quit a small
 * script replaces the .app, clears quarantine and opens it again.
 */
export class MacZipUpdater extends EventEmitter {
    autoDownload = true;
    autoInstallOnAppQuit = false;
    allowPrerelease = false;
    allowDowngrade = false;
    channel: string | null = 'latest';

    private feedUrl: string;
    private readonly currentVersion: string;
    private readonly arch: string;
    private file: MacUpdateFile | null = null;
    private version = '';
    private releaseDate?: string;
    private zipPath: string | null = null;
    private readonly downloadDirectory: string;
    private readonly fetchText: (url: string) => Promise<string>;
    private readonly downloadFile: MacZipUpdaterHooks['downloadFile'];
    private readonly hashFile: (filePath: string) => Promise<string>;
    private readonly appBundlePath: string;
    private readonly pid: number;
    private readonly writeScript: (path: string, body: string) => void;
    private readonly launchScript: (scriptPath: string, args: string[]) => void;
    private readonly quit: () => void;

    constructor(hooks: MacZipUpdaterHooks) {
        super();
        this.currentVersion = hooks.currentVersion;
        this.arch = hooks.arch ?? process.arch;
        this.feedUrl = (hooks.feedUrl ?? YAI_DESKTOP_UPDATE_FEED_URL).replace(
            /\/$/,
            ''
        );
        this.downloadDirectory =
            hooks.downloadDirectory ?? join(process.cwd(), 'yai-updates');
        this.fetchText = hooks.fetchText ?? defaultFetchText;
        this.downloadFile = hooks.downloadFile ?? defaultDownload;
        this.hashFile = hooks.hashFile ?? sha512Base64;
        this.appBundlePath =
            hooks.appBundlePath ?? macAppBundlePath(process.execPath);
        this.pid = hooks.pid ?? process.pid;
        this.writeScript =
            hooks.writeScript ??
            ((path, body) => {
                mkdirSync(dirname(path), { recursive: true });
                writeFileSync(path, body, { mode: 0o755 });
            });
        this.launchScript = hooks.launchScript ?? defaultLaunch;
        this.quit = hooks.quit ?? (() => undefined);
    }

    setFeedURL(options: { provider?: string; url?: string }): void {
        if (options.url) {
            this.feedUrl = options.url.replace(/\/$/, '');
        }
    }

    async checkForUpdates(): Promise<void> {
        this.emit('checking-for-update');
        const manifest = parseMacUpdateManifest(
            await this.fetchText(`${this.feedUrl}/latest-mac.yml`)
        );
        const file = pickMacUpdateFile(manifest, this.arch);
        if (
            !file ||
            !manifest.version ||
            compareAppVersions(manifest.version, this.currentVersion) <= 0
        ) {
            this.emit('update-not-available', {
                version: manifest.version || this.currentVersion,
            });
            return;
        }

        this.file = file;
        this.version = manifest.version;
        this.releaseDate = manifest.releaseDate;
        this.emit('update-available', {
            version: manifest.version,
            releaseDate: manifest.releaseDate,
            releaseName: manifest.version,
            releaseNotes: null,
        });
        if (this.autoDownload) {
            await this.downloadUpdate();
        }
    }

    async downloadUpdate(): Promise<string[]> {
        if (!this.file) {
            throw new Error('No macOS update is available');
        }
        mkdirSync(this.downloadDirectory, { recursive: true });
        const fileName = this.file.url.split('/').pop() || 'YAiPlayer-mac.zip';
        const destination = join(this.downloadDirectory, fileName);
        const url = new URL(this.file.url, `${this.feedUrl}/`).toString();
        await this.downloadFile?.(url, destination, (loaded, total) => {
            this.emit('download-progress', {
                percent: total > 0 ? (loaded / total) * 100 : 0,
                transferred: loaded,
                total,
            });
        });
        const actual = await this.hashFile(destination);
        if (actual !== this.file.sha512) {
            throw new Error('Update file failed the sha512 check');
        }
        this.zipPath = destination;
        this.emit('update-downloaded', {
            version: this.version,
            releaseDate: this.releaseDate,
            releaseName: this.version,
            releaseNotes: null,
        });
        return [destination];
    }

    quitAndInstall(): void {
        if (!this.zipPath) {
            throw new Error('The macOS update has not been downloaded');
        }
        const scriptPath = join(this.downloadDirectory, 'yai-apply-update.sh');
        const target = installTarget(this.appBundlePath);
        this.writeScript(scriptPath, applyScript());
        this.launchScript(scriptPath, [
            String(this.pid),
            this.zipPath,
            target,
        ]);
        this.quit();
    }
}

export function macAppBundlePath(execPath: string): string {
    const marker = '.app/';
    const index = execPath.indexOf(marker);
    if (index === -1) return '/Applications/YAiPlayer.app';
    return execPath.slice(0, index + '.app'.length);
}

function installTarget(bundlePath: string): string {
    if (
        bundlePath.startsWith('/Applications/') ||
        bundlePath.includes('/Applications/')
    ) {
        return bundlePath;
    }
    return '/Applications/YAiPlayer.app';
}

function applyScript(): string {
    return `#!/bin/bash
# YAiPlayer: replace the .app after the running copy quit. Keeps a backup and
# puts the old copy back if anything fails, so the user never loses the app.
set -u
pid="$1"
zip="$2"
target="$3"
log="$(dirname "$zip")/update.log"
exec >>"$log" 2>&1
echo "--- $(date) update to $target"
while kill -0 "$pid" 2>/dev/null; do
  sleep 0.2
done
sleep 0.4
work=$(mktemp -d)
backup="$work/old.app"
restore_and_open() {
  echo "update failed: $1"
  if [ -d "$backup" ]; then
    rm -rf "$target"
    ditto "$backup" "$target"
  fi
  rm -rf "$work"
  [ -d "$target" ] && open "$target"
  exit 1
}
if ! ditto -x -k "$zip" "$work/new"; then
  unzip -q "$zip" -d "$work/new" || restore_and_open "unzip"
fi
new=$(find "$work/new" -maxdepth 2 -name '*.app' -type d -print -quit)
[ -z "$new" ] && restore_and_open "no .app in zip"
if [ -d "$target" ]; then
  ditto "$target" "$backup" || restore_and_open "backup"
  rm -rf "$target" || restore_and_open "remove old"
fi
ditto "$new" "$target" || restore_and_open "copy new"
xattr -dr com.apple.quarantine "$target" || true
rm -rf "$work" "$zip"
open "$target"
`;
}

async function defaultFetchText(url: string): Promise<string> {
    const response = await fetch(url);
    if (!response.ok) {
        throw new Error(`Update feed request failed: ${response.status}`);
    }
    return response.text();
}

async function defaultDownload(
    url: string,
    destination: string,
    onProgress: (loaded: number, total: number) => void
): Promise<void> {
    const { createWriteStream } = await import('node:fs');
    const response = await fetch(url);
    if (!response.ok || !response.body) {
        throw new Error(`Update download failed: ${response.status}`);
    }
    const total = Number(response.headers.get('content-length') || 0);
    const reader = response.body.getReader();
    const stream = createWriteStream(destination);
    let loaded = 0;
    try {
        for (;;) {
            const chunk = await reader.read();
            if (chunk.done) break;
            loaded += chunk.value.byteLength;
            stream.write(chunk.value);
            onProgress(loaded, total);
        }
    } finally {
        await new Promise<void>((resolve) => stream.end(resolve));
    }
}

function defaultLaunch(scriptPath: string, args: string[]): void {
    const child = spawn('/bin/bash', [scriptPath, ...args], {
        detached: true,
        stdio: 'ignore',
    });
    child.unref();
}

export function createPackagedMacZipUpdater(currentVersion: string): MacZipUpdater {
    // Required only in the packaged Mac app. Tests build MacZipUpdater
    // with hooks and never load Electron.
    const { app } = require('electron') as typeof import('electron');
    return new MacZipUpdater({
        currentVersion,
        downloadDirectory: join(app.getPath('userData'), 'updates'),
        appBundlePath: macAppBundlePath(process.execPath),
        quit: () => app.quit(),
    });
}
