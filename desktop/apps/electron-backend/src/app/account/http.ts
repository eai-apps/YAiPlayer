import * as tls from 'node:tls';
import { createHash } from 'node:crypto';
import https, { type RequestOptions } from 'node:https';
import {
    ACCOUNT_API_HOST,
    RELAY_REMEMBER_MS,
    RELAYS,
    Relay,
    rewriteThroughRelay,
} from './relays';

export interface HttpRequest {
    method: string;
    url: string;
    headers: Record<string, string>;
    body?: string;
}

export interface HttpResponse {
    status: number;
    body: string;
}

export type Transport = (request: HttpRequest) => Promise<HttpResponse>;

export function isNetworkError(error: unknown): boolean {
    if (!error || typeof error !== 'object') return false;
    const code = (error as { code?: string }).code;
    return (
        code === 'ENOTFOUND' ||
        code === 'ECONNREFUSED' ||
        code === 'ECONNRESET' ||
        code === 'EAI_AGAIN' ||
        code === 'ETIMEDOUT' ||
        code === 'EHOSTUNREACH' ||
        code === 'ENETUNREACH' ||
        code === 'UND_ERR_CONNECT_TIMEOUT' ||
        error instanceof TypeError
    );
}

/** Direct call. HTTP status codes are returned; only a network failure throws. */
export function fetchTransport(timeoutMs = 15_000): Transport {
    return async (request) => {
        const controller = new AbortController();
        const timer = setTimeout(() => controller.abort(), timeoutMs);
        try {
            const response = await fetch(request.url, {
                method: request.method,
                headers: request.headers,
                body: request.body,
                signal: controller.signal,
            });
            return { status: response.status, body: await response.text() };
        } catch (error) {
            throw Object.assign(
                error instanceof Error ? error : new Error(String(error)),
                { code: (error as { code?: string })?.code ?? 'NETWORK' }
            );
        } finally {
            clearTimeout(timer);
        }
    };
}

/**
 * HTTPS to a relay with the pinned leaf certificate. The pin is checked right
 * after the TLS handshake and BEFORE any byte of the request (Authorization
 * token, password, body) is written, as Android does in its TrustManager.
 * `rejectUnauthorized` is off because the pin, not a public CA, is the identity.
 */
export function pinnedRelayTransport(expectedPin: string, timeoutMs = 15_000): Transport {
    const pin = expectedPin.toLowerCase();
    return (request) =>
        new Promise((resolve, reject) => {
            const url = new URL(request.url);
            const port = Number(url.port || 443);
            const socket = tls.connect({
                host: url.hostname,
                port,
                rejectUnauthorized: false,
                ALPNProtocols: ['http/1.1'],
            });
            socket.setTimeout(timeoutMs, () =>
                socket.destroy(new Error('relay timeout'))
            );
            socket.once('error', (error) => reject(error));
            socket.once('secureConnect', () => {
                const raw = socket.getPeerCertificate()?.raw;
                const got = raw
                    ? createHash('sha256').update(raw).digest('hex')
                    : '';
                if (got !== pin) {
                    socket.destroy();
                    reject(new Error('relay certificate mismatch'));
                    return;
                }
                const req = https.request(
                    {
                        protocol: url.protocol,
                        hostname: url.hostname,
                        port,
                        path: `${url.pathname}${url.search}`,
                        method: request.method,
                        headers: request.headers,
                        rejectUnauthorized: false,
                        createConnection: () => socket,
                    } as RequestOptions,
                    (res) => {
                        const chunks: Buffer[] = [];
                        res.on('data', (chunk) => chunks.push(chunk as Buffer));
                        res.on('end', () => {
                            socket.end();
                            resolve({
                                status: res.statusCode ?? 0,
                                body: Buffer.concat(chunks).toString('utf8'),
                            });
                        });
                    }
                );
                req.on('error', (error) => reject(error));
                if (request.body) req.write(request.body);
                req.end();
            });
        });
}

export class AccountHttp {
    private memory: { relay: Relay; since: number } | null = null;

    constructor(
        private readonly direct: Transport,
        private readonly relayTransport: (relay: Relay) => Transport = (relay) =>
            pinnedRelayTransport(relay.certSha256),
        private readonly now: () => number = () => Date.now(),
        private readonly rememberMs = RELAY_REMEMBER_MS
    ) {}

    /** Test hook: which relay is remembered, if any. */
    rememberedRelay(): number | null {
        return this.memory?.relay.number ?? null;
    }

    forgetRelay(): void {
        this.memory = null;
    }

    async request(
        path: string,
        init: {
            method?: string;
            headers?: Record<string, string>;
            body?: unknown;
            base: string;
        }
    ): Promise<HttpResponse> {
        const url = new URL(path, init.base).toString();
        const request: HttpRequest = {
            method: init.method ?? 'GET',
            url,
            headers: {
                accept: 'application/json',
                ...(init.body !== undefined
                    ? { 'content-type': 'application/json' }
                    : {}),
                ...(init.headers ?? {}),
            },
            body: init.body !== undefined ? JSON.stringify(init.body) : undefined,
        };
        const host = new URL(url).hostname;
        if (host !== ACCOUNT_API_HOST) return this.direct(request);

        const now = this.now();
        if (this.memory && now - this.memory.since >= this.rememberMs) {
            this.memory = null;
        }
        if (this.memory) {
            try {
                return await this.relayTransport(this.memory.relay)(
                    this.relayRequest(request, this.memory.relay)
                );
            } catch {
                this.memory = null;
            }
        }
        try {
            return await this.direct(request);
        } catch (directError) {
            let last = directError;
            for (const relay of RELAYS) {
                try {
                    const response = await this.relayTransport(relay)(
                        this.relayRequest(request, relay)
                    );
                    this.memory = { relay, since: now };
                    return response;
                } catch (error) {
                    last = error;
                }
            }
            throw last;
        }
    }

    private relayRequest(request: HttpRequest, relay: Relay): HttpRequest {
        return { ...request, url: rewriteThroughRelay(request.url, relay, '') };
    }
}
