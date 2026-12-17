import {
    AppUpdateChannel,
    YAI_DESKTOP_UPDATE_FEED_URL,
} from '@iptvnator/shared/interfaces';

export interface AppUpdateFeedOptions {
    provider: 'generic';
    url: string;
}

/**
 * The slice of electron-updater's `AppUpdater` the feed switch touches.
 * Kept structural so the service spec can drive it with a fake.
 */
export interface AppUpdateFeedTarget {
    allowPrerelease: boolean;
    allowDowngrade: boolean;
    channel: string | null;
    setFeedURL(options: AppUpdateFeedOptions): void;
}

/**
 * Points electron-updater at the permanent YAiPlayer feed.
 *
 * The metadata file is always `latest.yml` (and `latest-mac.yml` on macOS).
 * Assigning `channel` silently flips `allowDowngrade` to `true`, so that
 * flag is reset afterwards.
 */
export function applyAppUpdateChannel(
    updater: AppUpdateFeedTarget,
    _channel: AppUpdateChannel
): void {
    updater.setFeedURL({
        provider: 'generic',
        url: YAI_DESKTOP_UPDATE_FEED_URL,
    });
    updater.allowPrerelease = false;
    updater.channel = 'latest';
    updater.allowDowngrade = false;
}
