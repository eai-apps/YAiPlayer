import { ResolvedPortalPlayback } from '@iptvnator/shared/interfaces';
import { KitPlayRequest } from './kit-types';

/** Kit's stream as the app's players take one. */
export function toPlayback(request: KitPlayRequest): ResolvedPortalPlayback {
    const headers = { ...(request.headers ?? {}) };
    const take = (name: string): string | undefined => {
        const value = headers[name];
        delete headers[name];
        return value;
    };
    const userAgent = take('user-agent');
    const referer = take('referer');
    const origin = take('origin');
    return {
        streamUrl: request.url,
        title: request.title,
        isLive: request.live,
        // Films and one-shot portal links open where the app's own screens open them.
        preferEmbeddedMpv: !request.live,
        startTime: request.live ? 0 : (request.startTime ?? 0),
        ...(Object.keys(headers).length ? { headers } : {}),
        ...(userAgent ? { userAgent } : {}),
        ...(referer ? { referer } : {}),
        ...(origin ? { origin } : {}),
    };
}
