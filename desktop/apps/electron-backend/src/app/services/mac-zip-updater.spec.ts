import { mkdtempSync, readFileSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { createHash } from 'node:crypto';
import {
    MacZipUpdater,
    parseMacUpdateManifest,
    pickMacUpdateFile,
    sha512Base64,
} from './mac-zip-updater';

const MANIFEST = `version: 0.1.1
files:
  - url: YAiPlayer-Desktop-mac-arm64.zip
    sha512: ARMHASH
    size: 10
  - url: YAiPlayer-Desktop-mac-x64.zip
    sha512: X64HASH
    size: 20
path: YAiPlayer-Desktop-mac-arm64.zip
sha512: ARMHASH
releaseDate: '2026-12-17T18:00:00.000Z'
`;

describe('mac zip updater', () => {
    it('reads both architectures from latest-mac.yml', () => {
        const manifest = parseMacUpdateManifest(MANIFEST);
        expect(manifest.version).toBe('0.1.1');
        expect(pickMacUpdateFile(manifest, 'arm64')?.sha512).toBe('ARMHASH');
        expect(pickMacUpdateFile(manifest, 'x64')?.url).toBe(
            'YAiPlayer-Desktop-mac-x64.zip'
        );
    });

    it('downloads the zip, checks sha512, and launches the replace script', async () => {
        const directory = mkdtempSync(join(tmpdir(), 'yai-mac-'));
        const zip = join(directory, 'YAiPlayer-Desktop-mac-arm64.zip');
        writeFileSync(zip, 'zip-bytes');
        const hash = createHash('sha512').update('zip-bytes').digest('base64');
        const events: string[] = [];
        const updater = new MacZipUpdater({
            currentVersion: '0.1.0',
            arch: 'arm64',
            downloadDirectory: directory,
            appBundlePath: '/Applications/YAiPlayer.app',
            pid: 42,
            fetchText: async () => MANIFEST.replace('ARMHASH', hash).replace('X64HASH', 'other'),
            downloadFile: async (_url, destination) => {
                writeFileSync(destination, 'zip-bytes');
            },
            hashFile: sha512Base64,
            writeScript: (path, body) => writeFileSync(path, body),
            launchScript: (script, args) => {
                events.push(`${script}:${args.join(',')}`);
            },
            quit: () => events.push('quit'),
        });
        updater.on('update-available', () => events.push('available'));
        updater.on('update-downloaded', () => events.push('downloaded'));

        await updater.checkForUpdates();
        updater.quitAndInstall();

        expect(events).toEqual(['available', 'downloaded', expect.stringContaining('yai-apply-update.sh:42,'), 'quit']);
        const script = readFileSync(join(directory, 'yai-apply-update.sh'), 'utf8');
        expect(script).toContain('xattr -dr com.apple.quarantine');
        expect(script).toContain('ditto');
        expect(events[2]).toContain('/Applications/YAiPlayer.app');
    });

    it('rejects a zip whose sha512 does not match', async () => {
        const directory = mkdtempSync(join(tmpdir(), 'yai-mac-bad-'));
        const updater = new MacZipUpdater({
            currentVersion: '0.1.0',
            arch: 'arm64',
            autoDownload: false,
            downloadDirectory: directory,
            fetchText: async () => MANIFEST,
            downloadFile: async (_url, destination) => {
                writeFileSync(destination, 'nope');
            },
        } as never);
        updater.autoDownload = false;
        await updater.checkForUpdates();
        await expect(updater.downloadUpdate()).rejects.toThrow(/sha512/);
    });
});
