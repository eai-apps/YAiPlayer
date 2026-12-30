import { join } from 'node:path';
import { relayKitRequest, resolveKitFile } from './kit-protocol';

jest.mock('electron', () => ({ app: {}, protocol: {} }));

const ask = (url: string, headers = '') =>
    new Request(
        `yai-kit://app/kit-net?u=${encodeURIComponent(url)}`.replace(
            'yai-kit:',
            'https:'
        ),
        { headers: { 'x-yai-headers': encodeURIComponent(headers) } }
    );

describe('Kit protocol', () => {
    it('serves files of its own folder only', () => {
        expect(resolveKitFile('/app/kit', '/kit/js/app.js')).toBe(
            join('/app/kit', 'js', 'app.js')
        );
        for (const path of ['/kit/../../secret', '/kit/%2e%2e%2fsecret']) {
            expect(resolveKitFile('/app/kit', path)).toBe(
                join('/app/kit', 'secret')
            );
        }
        expect(resolveKitFile('/app/kit', '/other')).toBeNull();
    });

    it('passes the headers on and says where the answer came from', async () => {
        const send = jest.fn(async () => new Response('ok'));
        const answer = await relayKitRequest(
            ask('http://provider.example/list', 'cookie: mac=1'),
            send as never
        );
        expect(send).toHaveBeenCalledWith(
            'http://provider.example/list',
            expect.objectContaining({ headers: { cookie: 'mac=1' } })
        );
        expect(answer.headers.get('x-yai-url')).toBe(
            'http://provider.example/list'
        );
        expect(await answer.text()).toBe('ok');
    });

    it('refuses other schemes and marks an unreachable server', async () => {
        const failing = jest.fn(async () => {
            throw new Error('down');
        });
        expect((await relayKitRequest(ask('file:///etc/hosts'))).status).toBe(
            400
        );
        const answer = await relayKitRequest(
            ask('http://provider.example/'),
            failing as never
        );
        expect(answer.headers.get('x-yai-unreached')).toBe('1');
    });
});
