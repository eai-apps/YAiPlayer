import { spawn } from 'node:child_process';
import { createHash, X509Certificate } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { createServer, Server } from 'node:https';
import { AccountHttp, HttpRequest, Transport } from './http';
import { RELAYS } from './relays';

function ok(body = '{"ok":true}'): Transport {
    return async () => ({ status: 200, body });
}

function fail(message = 'offline'): Transport {
    return async () => {
        throw Object.assign(new Error(message), { code: 'ENOTFOUND' });
    };
}

const base = 'https://yaiplayer-api.yai-media-player.workers.dev/';

describe('account HTTP relays', () => {
    it('uses the direct request when it succeeds', async () => {
        const direct = jest.fn(ok('direct'));
        const relay = jest.fn(ok('relay'));
        const http = new AccountHttp(direct, () => relay);
        const response = await http.request('/v1/health', { base });
        expect(response.body).toBe('direct');
        expect(relay).not.toHaveBeenCalled();
        expect(http.rememberedRelay()).toBeNull();
    });

    it('tries relays in order and remembers the one that worked', async () => {
        const seen: string[] = [];
        const http = new AccountHttp(fail(), (relay) => async (request: HttpRequest) => {
            seen.push(`${relay.number}:${request.url}`);
            if (relay.number < 2) throw Object.assign(new Error('down'), { code: 'ECONNREFUSED' });
            return { status: 200, body: 'via-2' };
        });
        const first = await http.request('/v1/health', { base });
        expect(first.body).toBe('via-2');
        expect(seen.map((line) => line[0])).toEqual(['1', '2']);
        expect(http.rememberedRelay()).toBe(2);

        seen.length = 0;
        const second = await http.request('/v1/keys', { base });
        expect(second.body).toBe('via-2');
        expect(seen).toHaveLength(1);
        expect(seen[0].startsWith('2:')).toBe(true);
        expect(seen[0]).toContain(RELAYS[1].base);
    });

    it('forgets a relay after 30 minutes and tries direct again', async () => {
        let now = 1_000;
        const direct = jest.fn<ReturnType<Transport>, Parameters<Transport>>()
            .mockRejectedValueOnce(Object.assign(new Error('down'), { code: 'ENOTFOUND' }))
            .mockResolvedValueOnce({ status: 200, body: 'direct-again' });
        const http = new AccountHttp(
            direct,
            () => async () => ({ status: 200, body: 'relay' }),
            () => now
        );
        await http.request('/v1/health', { base });
        expect(http.rememberedRelay()).toBe(1);
        now += 30 * 60_000;
        const response = await http.request('/v1/health', { base });
        expect(response.body).toBe('direct-again');
        expect(http.rememberedRelay()).toBeNull();
    });

    it('does not fall back on an HTTP error', async () => {
        const relay = jest.fn(ok('relay'));
        const http = new AccountHttp(async () => ({ status: 401, body: '{}' }), () => relay);
        const response = await http.request('/v1/auth/login', { method: 'POST', base, body: {} });
        expect(response.status).toBe(401);
        expect(relay).not.toHaveBeenCalled();
    });
});

describe('pinned relay certificate', () => {
    let server: Server;
    let pin: string;
    let port: number;
    let requests = 0;

    beforeAll(async () => {
        await new Promise<void>((resolve, reject) => {
            const run = spawn('openssl', [
                'req', '-x509', '-newkey', 'rsa:2048', '-keyout', '/tmp/yai-relay.key',
                '-out', '/tmp/yai-relay.crt', '-days', '1', '-nodes', '-subj', '/CN=relay-test',
            ]);
            let err = '';
            run.stderr.on('data', (chunk) => (err += chunk));
            run.on('close', (code) => (code === 0 ? resolve() : reject(new Error(err))));
        });
        const certPem = readFileSync('/tmp/yai-relay.crt');
        const keyPem = readFileSync('/tmp/yai-relay.key');
        pin = createHash('sha256').update(new X509Certificate(certPem).raw).digest('hex');
        server = createServer({ cert: certPem, key: keyPem }, (_req, res) => {
            requests += 1;
            res.writeHead(200, { 'content-type': 'application/json' });
            res.end('{"ok":true}');
        });
        await new Promise<void>((resolve) => server.listen(0, '127.0.0.1', resolve));
        port = (server.address() as { port: number }).port;
    });

    afterAll(async () => {
        await new Promise<void>((resolve) => server.close(() => resolve()));
    });

    it('accepts the pinned certificate and rejects a different pin', async () => {
        requests = 0;
        const { pinnedRelayTransport } = await import('./http');
        const good = await pinnedRelayTransport(pin)({
            method: 'GET',
            url: `https://127.0.0.1:${port}/v1/health`,
            headers: {},
        });
        expect(good.status).toBe(200);
        await expect(
            pinnedRelayTransport('ab'.repeat(32))({
                method: 'GET',
                url: `https://127.0.0.1:${port}/v1/health`,
                headers: {},
            })
        ).rejects.toThrow(/certificate mismatch/);
        // The request (token, password) never reached a relay with a wrong certificate.
        expect(requests).toBe(1);
    });
});
