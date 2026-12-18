import { cpSync, existsSync, mkdirSync, readdirSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';

export const YAI_APP_NAME = 'YAiPlayer';
export const LEGACY_IPTVNATOR_PROFILE = 'iptvnator';

interface ProfileApp {
    setName(name: string): void;
    setPath(name: string, path: string): void;
    getPath(name: 'appData' | 'userData'): string;
}

/**
 * The packaged app used to call `setName('iptvnator')`, so settings lived in
 * that folder. The name is YAiPlayer now. Copy the old folder once, before
 * anything opens the new one, and keep the old folder on disk.
 */
export function migrateLegacyIptvnatorProfile(app: ProfileApp): void {
    app.setName(YAI_APP_NAME);
    const appData = app.getPath('appData');
    const next = join(appData, YAI_APP_NAME);
    const previous = join(appData, LEGACY_IPTVNATOR_PROFILE);
    const marker = join(next, '.migrated-from-iptvnator');

    if (existsSync(previous) && !existsSync(marker)) {
        const occupied =
            existsSync(next) &&
            readdirSync(next).some(
                (name) =>
                    name !== '.migrated-from-iptvnator' && !name.startsWith('.')
            );
        if (!occupied) {
            mkdirSync(next, { recursive: true });
            cpSync(previous, next, { recursive: true, force: false });
        }
        mkdirSync(next, { recursive: true });
        writeFileSync(marker, `${new Date().toISOString()}\n`);
    }

    app.setPath('userData', next);
}
