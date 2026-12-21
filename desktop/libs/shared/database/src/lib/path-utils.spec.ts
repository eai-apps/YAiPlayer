const homedirMock = jest.fn<string, []>();

jest.mock('os', () => ({
    ...jest.requireActual('os'),
    homedir: () => homedirMock(),
}));

import {
    existsSync,
    mkdirSync,
    mkdtempSync,
    readFileSync,
    rmSync,
    writeFileSync,
} from 'fs';
import { tmpdir } from 'os';
import { join } from 'path';
import {
    IPTVNATOR_DATA_DIR_ENV,
    IPTVNATOR_E2E_DATA_DIR_ENV,
    getElectronConfigDirectory,
    getElectronUserDataPath,
    getIptvnatorDataRoot,
    getIptvnatorDatabaseDirectory,
    getIptvnatorDatabasePath,
    migrateLegacyDataRoot,
} from './path-utils';

describe('path-utils', () => {
    let tempRoot: string;
    let originalEnvValue: string | undefined;
    let originalDataDirValue: string | undefined;

    beforeEach(() => {
        tempRoot = mkdtempSync(join(tmpdir(), 'iptvnator-path-utils-'));
        homedirMock.mockReturnValue(join(tempRoot, 'home'));
        originalEnvValue = process.env[IPTVNATOR_E2E_DATA_DIR_ENV];
        delete process.env[IPTVNATOR_E2E_DATA_DIR_ENV];
        originalDataDirValue = process.env[IPTVNATOR_DATA_DIR_ENV];
        delete process.env[IPTVNATOR_DATA_DIR_ENV];
    });

    afterEach(() => {
        if (originalEnvValue === undefined) {
            delete process.env[IPTVNATOR_E2E_DATA_DIR_ENV];
        } else {
            process.env[IPTVNATOR_E2E_DATA_DIR_ENV] = originalEnvValue;
        }
        if (originalDataDirValue === undefined) {
            delete process.env[IPTVNATOR_DATA_DIR_ENV];
        } else {
            process.env[IPTVNATOR_DATA_DIR_ENV] = originalDataDirValue;
        }
        rmSync(tempRoot, { force: true, recursive: true });
    });

    it('uses and creates IPTVNATOR_DATA_DIR as the data root', () => {
        const dataDir = join(tempRoot, 'volume');
        process.env[IPTVNATOR_DATA_DIR_ENV] = ` ${dataDir} `;

        expect(getIptvnatorDataRoot()).toBe(dataDir);
        expect(existsSync(dataDir)).toBe(true);
        expect(getIptvnatorDatabasePath()).toBe(
            join(dataDir, 'databases', 'yaiplayer.db')
        );
    });

    it('isolates a selected server profile without changing the standalone data root', () => {
        const previous = process.env['IPTVNATOR_SOURCE_PROFILE'];
        const profile = 'a'.repeat(64);
        process.env['IPTVNATOR_SOURCE_PROFILE'] = profile;
        process.env[IPTVNATOR_DATA_DIR_ENV] = tempRoot;
        try {
            expect(getIptvnatorDatabasePath()).toBe(join(tempRoot, 'server-profiles', profile, 'databases', 'yaiplayer.db'));
            expect(getIptvnatorDataRoot()).toBe(tempRoot);
            process.env['IPTVNATOR_SOURCE_PROFILE'] = '../outside';
            expect(getIptvnatorDatabasePath()).toBe(join(tempRoot, 'databases', 'yaiplayer.db'));
        } finally {
            if (previous === undefined) delete process.env['IPTVNATOR_SOURCE_PROFILE'];
            else process.env['IPTVNATOR_SOURCE_PROFILE'] = previous;
        }
    });

    it('lets the E2E override win over IPTVNATOR_DATA_DIR', () => {
        const e2eDir = join(tempRoot, 'e2e');
        process.env[IPTVNATOR_E2E_DATA_DIR_ENV] = e2eDir;
        process.env[IPTVNATOR_DATA_DIR_ENV] = join(tempRoot, 'volume');

        expect(getIptvnatorDataRoot()).toBe(e2eDir);
    });

    it('ignores a blank IPTVNATOR_DATA_DIR', () => {
        process.env[IPTVNATOR_DATA_DIR_ENV] = '   ';

        expect(getIptvnatorDataRoot()).toBe(
            join(tempRoot, 'home', '.yaiplayer')
        );
    });

    it('uses and creates the E2E data dir override when the env variable is set', () => {
        const e2eDataDir = join(tempRoot, 'e2e-data');
        process.env[IPTVNATOR_E2E_DATA_DIR_ENV] = e2eDataDir;

        expect(getIptvnatorDataRoot()).toBe(e2eDataDir);
        expect(existsSync(e2eDataDir)).toBe(true);
    });

    it('falls back to ~/.yaiplayer when the env override is blank', () => {
        process.env[IPTVNATOR_E2E_DATA_DIR_ENV] = '   ';

        const expectedRoot = join(tempRoot, 'home', '.yaiplayer');

        expect(getIptvnatorDataRoot()).toBe(expectedRoot);
        expect(existsSync(expectedRoot)).toBe(true);
    });

    it('places the databases directory and database file under the data root', () => {
        const e2eDataDir = join(tempRoot, 'e2e-data');
        process.env[IPTVNATOR_E2E_DATA_DIR_ENV] = e2eDataDir;

        const databaseDirectory = getIptvnatorDatabaseDirectory();

        expect(databaseDirectory).toBe(join(e2eDataDir, 'databases'));
        expect(existsSync(databaseDirectory)).toBe(true);
        expect(getIptvnatorDatabasePath()).toBe(
            join(e2eDataDir, 'databases', 'yaiplayer.db')
        );
    });

    it('returns null Electron user-data and config paths outside E2E runs', () => {
        expect(getElectronUserDataPath()).toBeNull();
        expect(getElectronConfigDirectory()).toBeNull();
    });

    it('creates Electron user-data and config directories under the E2E root', () => {
        const e2eDataDir = join(tempRoot, 'e2e-data');
        process.env[IPTVNATOR_E2E_DATA_DIR_ENV] = e2eDataDir;

        const userDataPath = getElectronUserDataPath();
        const configDirectory = getElectronConfigDirectory();

        expect(userDataPath).toBe(join(e2eDataDir, 'user-data'));
        expect(configDirectory).toBe(join(e2eDataDir, 'config'));
        expect(existsSync(userDataPath as string)).toBe(true);
        expect(existsSync(configDirectory as string)).toBe(true);
    });

    describe('YaiPlayer data folder', () => {
        const home = () => join(tempRoot, 'home');
        const seedLegacy = () => {
            const db = join(home(), '.iptvnator', 'databases');
            mkdirSync(db, { recursive: true });
            writeFileSync(join(db, 'iptvnator.db'), 'sqlite-bytes');
            writeFileSync(join(home(), '.iptvnator', 'settings.json'), '{}');
        };

        it('keeps using ~/.iptvnator until a verified copy exists', () => {
            seedLegacy();
            expect(getIptvnatorDataRoot()).toBe(join(home(), '.iptvnator'));
        });

        it('copies ~/.iptvnator once and never touches the old folder', () => {
            seedLegacy();
            migrateLegacyDataRoot();
            expect(getIptvnatorDataRoot()).toBe(join(home(), '.yaiplayer'));
            expect(readFileSync(join(home(), '.yaiplayer', 'databases', 'iptvnator.db'), 'utf8')).toBe('sqlite-bytes');
            expect(readFileSync(join(home(), '.iptvnator', 'databases', 'iptvnator.db'), 'utf8')).toBe('sqlite-bytes');
            // A second start does not copy again over newer data.
            writeFileSync(join(home(), '.yaiplayer', 'databases', 'iptvnator.db'), 'newer');
            migrateLegacyDataRoot();
            expect(readFileSync(join(home(), '.yaiplayer', 'databases', 'iptvnator.db'), 'utf8')).toBe('newer');
        });

        it('postpones the copy while the old database is open', () => {
            seedLegacy();
            writeFileSync(join(home(), '.iptvnator', 'databases', 'iptvnator.db-wal'), 'pending');
            const lines: string[] = [];
            migrateLegacyDataRoot((line) => lines.push(line));
            expect(lines.join()).toContain('postponed');
            expect(getIptvnatorDataRoot()).toBe(join(home(), '.iptvnator'));
        });

        it('replaces a half-finished copy left by an interrupted start', () => {
            seedLegacy();
            mkdirSync(join(home(), '.yaiplayer'), { recursive: true });
            writeFileSync(join(home(), '.yaiplayer', 'partial'), 'x');
            migrateLegacyDataRoot();
            expect(existsSync(join(home(), '.yaiplayer', 'partial'))).toBe(false);
            expect(getIptvnatorDataRoot()).toBe(join(home(), '.yaiplayer'));
        });
    });
});
