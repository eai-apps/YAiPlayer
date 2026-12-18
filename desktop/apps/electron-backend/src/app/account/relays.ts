/** Relays from Android `ApiRoutes.kt`. The pin is the SHA-256 of the leaf certificate. */
export interface Relay {
    readonly number: number;
    readonly id: string;
    readonly base: string;
    readonly certSha256: string;
}

export const RELAYS: readonly Relay[] = [
    {
        number: 1,
        id: 'operator',
        base: 'https://194.26.203.2:8443',
        certSha256:
            '1311c85f3584b8627cf6434355338982486a5cf59cee06c8ebe0a5d243fdefe9',
    },
    {
        number: 2,
        id: 'dutch',
        base: 'https://130.49.185.16:8443',
        certSha256:
            '771205b3c5f3f4ac42964970916926e5c20cff0c5d3fd2c44922351205213e40',
    },
    {
        number: 3,
        id: 'moldova',
        base: 'https://143.246.223.135:9443',
        certSha256:
            '19c36be67ba4ee96d079c21987cff457668face6db5e803aee7c24376d5fa3b9',
    },
];

/** Account API host → path prefix on the relay (empty: the relay's root is the API). */
export const ACCOUNT_API_HOST = 'yaiplayer-api.yai-media-player.workers.dev';

export const RELAY_REMEMBER_MS = 30 * 60_000;

export function rewriteThroughRelay(
    url: string,
    relay: Relay,
    prefix = ''
): string {
    const parsed = new URL(url);
    const path = parsed.pathname + parsed.search;
    return relay.base.replace(/\/$/, '') + prefix + path;
}
