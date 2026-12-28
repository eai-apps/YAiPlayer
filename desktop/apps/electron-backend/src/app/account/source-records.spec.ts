import { AccountApi, AccountRecord, SyncChange } from './client';
import { emptySession } from './session';
import { keepSourceRecords, pushSourceReports, serverHasReports, settingsOps } from './source-records';

const link = { recordId: 'r1', localId: 'l1', fingerprint: '', rev: 1, updatedAt: 1, profileId: 'subprofile' };

function server(version: string, conflict?: AccountRecord) {
    const sent: SyncChange[] = [];
    let rev = 10;
    const api = {
        async health() {
            return { version };
        },
        async postSync(_token: string, changes: SyncChange[]) {
            sent.push(...changes);
            if (conflict) return { applied: [], conflicts: [{ id: conflict.id, server: conflict }] };
            return { applied: changes.map((change) => ({ id: change.id, rev: ++rev })), conflicts: [] };
        },
    };
    return { api: api as unknown as AccountApi, sent };
}

const report = { localId: 'l1', channels: 53, playlistAt: 1000, newChannels: ['Первый'] };

describe('source reports (SYNC_API §17)', () => {
    it('compares server versions', () => {
        expect(serverHasReports('1.4.9')).toBe(false);
        expect(serverHasReports('1.5.0')).toBe(true);
        expect(serverHasReports('2.0.0')).toBe(true);
        expect(serverHasReports('')).toBe(false);
    });

    it('sends nothing to a server older than 1.5.0', async () => {
        const cloud = server('1.4.0');
        await pushSourceReports(emptySession(), [report], [link], cloud.api, 't', 'main', 'KM6');
        expect(cloud.sent).toEqual([]);
    });

    it('writes to the source home profile once, and again only when something changed', async () => {
        const cloud = server('1.5.0');
        const state = emptySession();
        const push = (next: typeof report) =>
            pushSourceReports(state, [next], [link], cloud.api, 't', 'main', 'KM6', 5);
        expect(await push(report)).toBe(1);
        expect(await push(report)).toBe(0);
        expect(cloud.sent[0]).toMatchObject({
            id: 'st_r1',
            profileId: 'subprofile',
            kind: 'source_status',
            baseRev: 0,
            data: { source: 'r1', device: 'KM6', at: 5, channels: 53, newChannels: ['Первый'] },
        });
        expect(await push({ ...report, channels: 54 })).toBe(1);
        expect(cloud.sent[1].baseRev).toBe(11);
    });

    it('takes the server revision after a conflict and sends again', async () => {
        const state = emptySession();
        const other = { id: 'st_r1', rev: 7, data: {} } as unknown as AccountRecord;
        await pushSourceReports(state, [report], [link], server('1.5.0', other).api, 't', 'main', 'KM6');
        const cloud = server('1.5.0');
        await pushSourceReports(state, [report], [link], cloud.api, 't', 'main', 'KM6');
        expect(cloud.sent[0].baseRev).toBe(7);
    });

    it('applies a settings revision once, by record id, not by local number', () => {
        const state = emptySession();
        keepSourceRecords(state, [
            {
                id: 'ss_r1',
                kind: 'source_settings',
                rev: 3,
                deleted: false,
                data: { source: 'r1', playlistRefresh: 'HOURS_12', epgRefresh: 'WEEKLY' },
            } as unknown as AccountRecord,
        ]);
        expect(settingsOps(state, [link])).toEqual([
            {
                op: 'source-settings',
                recordId: 'r1',
                localId: 'l1',
                playlistRefresh: 'HOURS_12',
                epgRefresh: undefined,
                rev: 3,
            },
        ]);
        state.settingsRevs = { r1: 3 };
        expect(settingsOps(state, [link])).toEqual([]);
    });
});
