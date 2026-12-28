import { emptySession, SessionData } from './session';
import { ReportPorts, SeenNames, reportSource } from './source-reports';

function setup(version = '1.5.0') {
    const sent: any[] = [];
    const seen = new Map<string, SeenNames>();
    const api = {
        health: async () => ({ ok: true, version }),
        postSync: async (_token: string, changes: any[]) => {
            sent.push(...changes);
            return { applied: changes.map((c) => ({ id: c.id, rev: sent.length })), conflicts: [] };
        },
    } as any;
    const ports: ReportPorts = {
        device: 'PC',
        catalogue: async () => ({ channels: [], movies: [], series: [], channelKeys: [] }),
        countWithEpg: async (keys) => keys.length - 1,
        readSeen: async (rid) => seen.get(rid) ?? null,
        writeSeen: async (rid, value) => void seen.set(rid, value),
    };
    const state: SessionData = {
        ...emptySession(),
        profileLinks: [{ serverId: 'main', localId: 'default', name: 'sly', isMain: true }],
        sourceLinks: [
            { recordId: 'r1', localId: 'l1', fingerprint: '', rev: 1, updatedAt: 1, profileId: 'tv' },
        ],
    };
    return { api, ports, state, sent };
}

describe('source reports', () => {
    it('sends counts to the profile that owns the source, without news at first', async () => {
        const { api, ports, state, sent } = setup();
        const result = await reportSource(
            state,
            { localId: 'l1', epgAt: 5, channels: ['A', 'B'], channelKeys: ['a', 'b'] },
            api, 't', ports, 100
        );
        expect(result).toBe('sent');
        expect(sent[0]).toMatchObject({ id: 'st_r1', profileId: 'tv', kind: 'source_status' });
        expect(sent[0].data).toEqual({
            source: 'r1', device: 'PC', at: 100, epgAt: 5, channels: 2, withEpg: 1, noEpg: 1,
        });
    });

    it('sends only changes and names what appeared', async () => {
        const { api, ports, state, sent } = setup();
        const input = { localId: 'l1', channels: ['A'] };
        await reportSource(state, input, api, 't', ports, 100);
        expect(await reportSource(state, input, api, 't', ports, 200)).toBe('unchanged');
        await reportSource(state, { localId: 'l1', channels: ['A', 'New'] }, api, 't', ports, 300);
        expect(sent[1].data).toMatchObject({ newChannels: ['New'], newAt: 300 });
        expect(sent[1].baseRev).toBe(1);
    });

    it('writes nothing to a server older than 1.5.0', async () => {
        const { api, ports, state, sent } = setup('1.4.9');
        const result = await reportSource(state, { localId: 'l1', channels: ['A'] }, api, 't', ports, 1);
        expect(result).toBe('old-server');
        expect(sent).toHaveLength(0);
    });
});
