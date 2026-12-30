import { app, protocol } from 'electron';
import { existsSync } from 'node:fs';
import { readFile } from 'node:fs/promises';
import { extname, join, normalize, resolve, sep } from 'node:path';

/** The Kit theme's page and its way to providers: `yai-kit://app/…`. */
export const KIT_SCHEME = 'yai-kit';

export const KIT_SCHEME_PRIVILEGES = {
    scheme: KIT_SCHEME,
    privileges: {
        secure: true,
        standard: true,
        supportFetchAPI: true,
        stream: true,
    },
};

const TYPES: Record<string, string> = {
    '.html': 'text/html; charset=utf-8',
    '.js': 'text/javascript; charset=utf-8',
    '.css': 'text/css; charset=utf-8',
    '.json': 'application/json',
    '.svg': 'image/svg+xml',
    '.png': 'image/png',
    '.wasm': 'application/wasm',
    '.woff2': 'font/woff2',
};

/** `kit/` sits next to `electron-backend/` in the package, in the repo in dev. */
function kitRoot(): string {
    const packaged = join(__dirname, '..', 'kit');
    return existsSync(packaged)
        ? packaged
        : join(app.getAppPath(), '..', '..', '..', 'kit');
}

/** A file of the theme, or null when the path leaves its folder. */
export function resolveKitFile(root: string, pathname: string): string | null {
    let path: string;
    try {
        path = decodeURIComponent(pathname);
    } catch {
        return null;
    }
    if (!path.startsWith('/kit/')) return null;
    const file = resolve(root, `.${normalize(path.slice('/kit'.length))}`);
    return file.startsWith(resolve(root) + sep) ? file : null;
}

function sentHeaders(value: string | null): Record<string, string> {
    const headers: Record<string, string> = {};
    let text = '';
    try {
        text = decodeURIComponent(value ?? '');
    } catch {
        return headers;
    }
    for (const line of text.split('\n')) {
        const at = line.indexOf(':');
        if (at > 0)
            headers[line.slice(0, at).trim()] = line.slice(at + 1).trim();
    }
    return headers;
}

/** A provider asked for the page, which the browser's own rules would refuse. */
export async function relayKitRequest(
    request: Request,
    send: typeof fetch = fetch
): Promise<Response> {
    const address = new URL(request.url).searchParams.get('u') ?? '';
    if (!/^https?:\/\//i.test(address)) {
        return new Response(null, { status: 400 });
    }
    const body = ['GET', 'HEAD'].includes(request.method)
        ? undefined
        : await request.arrayBuffer();
    try {
        const answer = await send(address, {
            method: request.method,
            headers: sentHeaders(request.headers.get('x-yai-headers')),
            body,
            signal: request.signal,
        });
        const headers = new Headers();
        const type = answer.headers.get('content-type');
        if (type) headers.set('content-type', type);
        headers.set('x-yai-url', encodeURI(answer.url || address));
        return new Response(answer.body, { status: answer.status, headers });
    } catch {
        // The address carries credentials: nothing about it is logged.
        return new Response(null, {
            status: 502,
            headers: { 'x-yai-unreached': '1' },
        });
    }
}

export function handleKitProtocol(): void {
    protocol.handle(KIT_SCHEME, async (request) => {
        const url = new URL(request.url);
        if (url.hostname !== 'app') return new Response(null, { status: 404 });
        if (url.pathname === '/kit-net') return relayKitRequest(request);
        const file = resolveKitFile(kitRoot(), url.pathname);
        if (!file) return new Response(null, { status: 404 });
        try {
            // Reads from inside the package's archive as well.
            return new Response(new Uint8Array(await readFile(file)), {
                headers: {
                    'content-type':
                        TYPES[extname(file).toLowerCase()] ??
                        'application/octet-stream',
                },
            });
        } catch {
            return new Response(null, { status: 404 });
        }
    });
}
