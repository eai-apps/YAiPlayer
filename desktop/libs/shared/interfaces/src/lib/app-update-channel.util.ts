/**
 * Desktop update channel. Electron only.
 *
 * Both saved values read the same YAiPlayer feed (`desktop-latest`).
 * The old upstream repositories are not used. The value is persisted with
 * the other settings and mirrored into the main process because the startup
 * check runs before any renderer exists.
 */
export type AppUpdateChannel = 'stable' | 'nightly';

export const APP_UPDATE_CHANNELS: readonly AppUpdateChannel[] = [
    'stable',
    'nightly',
];

export const DEFAULT_APP_UPDATE_CHANNEL: AppUpdateChannel = 'stable';

/**
 * Prerelease identifier every nightly version carries
 * (`0.23.1-nightly.20260915.1234`). The nightly build sets the same name as
 * electron-builder's publish channel, which names the updater metadata
 * (`nightly-mac.yml`, `nightly.yml`, `nightly-linux.yml`), and
 * electron-updater matches release tags on the same identifier.
 */
export const NIGHTLY_PRERELEASE_TAG = 'nightly';

/** Collapses anything that is not a known channel to `stable`. */
export function normalizeAppUpdateChannel(value: unknown): AppUpdateChannel {
    return APP_UPDATE_CHANNELS.includes(value as AppUpdateChannel)
        ? (value as AppUpdateChannel)
        : DEFAULT_APP_UPDATE_CHANNEL;
}

/**
 * No page is opened from the interface. The app downloads the update itself.
 * The argument is kept so existing callers still compile.
 */
export function appUpdateReleasesPageUrl(
    _channel?: AppUpdateChannel
): string {
    return '';
}

export function appUpdateReleasesListUrl(
    _channel?: AppUpdateChannel
): string {
    return '';
}

export function appUpdateReleasesApiUrl(_channel?: AppUpdateChannel): string {
    return '';
}

const VERSION_PATTERN =
    /^v?(\d+)\.(\d+)\.(\d+)(?:-([0-9A-Za-z.-]+))?(?:\+[0-9A-Za-z.-]+)?$/;

interface ParsedAppVersion {
    core: [number, number, number];
    prerelease: string[];
}

export function parseAppVersion(
    value: string | null | undefined
): ParsedAppVersion | null {
    const match = (value ?? '').trim().match(VERSION_PATTERN);

    if (!match) {
        return null;
    }

    return {
        core: [Number(match[1]), Number(match[2]), Number(match[3])],
        prerelease: match[4] ? match[4].split('.') : [],
    };
}

/** The channel a build belongs to, read from its version string. */
export function appVersionChannel(
    version: string | null | undefined
): AppUpdateChannel {
    return parseAppVersion(version)?.prerelease[0] === NIGHTLY_PRERELEASE_TAG
        ? 'nightly'
        : 'stable';
}

function compareIdentifiers(left: string, right: string): number {
    const leftNumeric = /^\d+$/.test(left);
    const rightNumeric = /^\d+$/.test(right);

    if (leftNumeric && rightNumeric) {
        return Math.sign(Number(left) - Number(right));
    }

    // Semver: numeric identifiers always have lower precedence.
    if (leftNumeric !== rightNumeric) {
        return leftNumeric ? -1 : 1;
    }

    return left < right ? -1 : left > right ? 1 : 0;
}

/**
 * Semver precedence for the version strings the updater sees: core
 * numbers first, then a release outranks its own prereleases, then the
 * prerelease identifiers left to right. Unparseable input compares as
 * equal so a junk version can never look like an update.
 */
export function compareAppVersions(left: string, right: string): number {
    const parsedLeft = parseAppVersion(left);
    const parsedRight = parseAppVersion(right);

    if (!parsedLeft || !parsedRight) {
        return 0;
    }

    for (let index = 0; index < 3; index += 1) {
        const difference = parsedLeft.core[index] - parsedRight.core[index];

        if (difference !== 0) {
            return Math.sign(difference);
        }
    }

    if (parsedLeft.prerelease.length === 0) {
        return parsedRight.prerelease.length === 0 ? 0 : 1;
    }

    if (parsedRight.prerelease.length === 0) {
        return -1;
    }

    const length = Math.max(
        parsedLeft.prerelease.length,
        parsedRight.prerelease.length
    );

    for (let index = 0; index < length; index += 1) {
        const leftIdentifier = parsedLeft.prerelease[index];
        const rightIdentifier = parsedRight.prerelease[index];

        if (leftIdentifier === undefined) {
            return -1;
        }

        if (rightIdentifier === undefined) {
            return 1;
        }

        const difference = compareIdentifiers(leftIdentifier, rightIdentifier);

        if (difference !== 0) {
            return difference;
        }
    }

    return 0;
}

/**
 * Marker the main process puts into the release-notes rejection when a
 * version has no published GitHub release. `ipcRenderer.invoke` strips every
 * custom property off a rejection and wraps the message, so the renderer can
 * only recognise the case by this text.
 */
export const APP_UPDATE_RELEASE_NOTES_NOT_FOUND_MARKER =
    'Release notes were not found for';

export function buildAppUpdateReleaseNotesNotFoundMessage(
    version: string | undefined
): string {
    return `${APP_UPDATE_RELEASE_NOTES_NOT_FOUND_MARKER} ${version ?? 'latest release'}`;
}

export function isAppUpdateReleaseNotesNotFoundMessage(
    message: string | null | undefined
): boolean {
    return Boolean(
        message?.includes(APP_UPDATE_RELEASE_NOTES_NOT_FOUND_MARKER)
    );
}
