import { AccountApi, AccountRecord, SyncChange } from './client';
import { SessionData, SourceLink } from './session';

/**
 * What a device tells the cabinet about a source, and the refresh settings the
 * cabinet sends back (SYNC_API §17). Only the Android shell takes part: it is
 * the one that hands `reports` to the sync.
 */
export interface SourceReport {
    localId: string;
    playlistAt?: number;
    epgAt?: number;
    channels?: number;
    movies?: number;
    series?: number;
    withEpg?: number;
    noEpg?: number;
    newChannels?: string[];
    newMovies?: string[];
    newSeries?: string[];
    newAt?: number;
}

export interface SettingsOp {
    op: 'source-settings';
    recordId: string;
    localId: string;
    playlistRefresh?: string;
    epgRefresh?: string;
    rev: number;
}

const KINDS = new Set(['source_status', 'source_settings']);
const NUMBERS = ['playlistAt', 'epgAt', 'channels', 'movies', 'series', 'withEpg', 'noEpg', 'newAt'] as const;
const NAMES = ['newChannels', 'newMovies', 'newSeries'] as const;
const PLAYLIST_VALUE = /^(OFF|STARTUP|HOURS_(6|12)|MANUAL:\d{1,2})$/;
const EPG_VALUE = /^(OFF|STARTUP|HOURS_(1|3|6|12|24|48)|MANUAL:\d{1,2})$/;

export function serverHasReports(version: string): boolean {
    const [major = 0, minor = 0] = version.split('.').map((part) => Number(part) || 0);
    return major > 1 || (major === 1 && minor >= 5);
}

export function keepSourceRecords(state: SessionData, pulled: readonly AccountRecord[]): void {
    const kept = (state.reportRecords = state.reportRecords ?? {});
    for (const record of pulled) {
        if (!KINDS.has(record.kind)) continue;
        if (record.deleted) delete kept[record.id];
        else kept[record.id] = { rev: record.rev, data: record.data ?? {} };
    }
}

/** Settings chosen in the cabinet that this device has not applied yet. */
export function settingsOps(state: SessionData, links: readonly SourceLink[]): SettingsOp[] {
    const ops: SettingsOp[] = [];
    for (const link of links) {
        const record = state.reportRecords?.[`ss_${link.recordId}`];
        if (!record || state.settingsRevs?.[link.recordId] === record.rev) continue;
        const playlist = record.data['playlistRefresh'];
        const epg = record.data['epgRefresh'];
        ops.push({
            op: 'source-settings',
            recordId: link.recordId,
            localId: link.localId,
            playlistRefresh: typeof playlist === 'string' && PLAYLIST_VALUE.test(playlist) ? playlist : undefined,
            epgRefresh: typeof epg === 'string' && EPG_VALUE.test(epg) ? epg : undefined,
            rev: record.rev,
        });
    }
    return ops;
}

function reportData(recordId: string, report: SourceReport): Record<string, unknown> {
    const data: Record<string, unknown> = { source: recordId };
    for (const key of NUMBERS) {
        const value = report[key];
        if (typeof value === 'number' && Number.isFinite(value) && value >= 0) data[key] = Math.round(value);
    }
    for (const key of NAMES) {
        const value = report[key];
        if (Array.isArray(value) && value.length) data[key] = value.slice(0, 50).map((name) => String(name).slice(0, 80));
    }
    return data;
}

/** Sends the reports that differ from what this device sent last. An older server gets nothing. */
export async function pushSourceReports(
    state: SessionData,
    reports: readonly SourceReport[],
    links: readonly SourceLink[],
    api: AccountApi,
    token: string,
    mainProfileId: string,
    device: string,
    now = Date.now()
): Promise<number> {
    const sent = (state.reportSent = state.reportSent ?? {});
    const kept = (state.reportRecords = state.reportRecords ?? {});
    const signatures = new Map<string, { rid: string; signature: string; data: Record<string, unknown> }>();
    const changes: SyncChange[] = [];
    for (const report of reports) {
        const link = links.find((item) => item.localId === report.localId);
        if (!link) continue;
        const id = `st_${link.recordId}`;
        const data = reportData(link.recordId, report);
        // Nothing but the time and the source is not news.
        if (Object.keys(data).length < 2) continue;
        const signature = JSON.stringify(data);
        if (sent[link.recordId] === signature) continue;
        const full = { ...data, device: device.slice(0, 40), at: now };
        changes.push({
            id,
            profileId: link.profileId ?? mainProfileId,
            kind: 'source_status',
            data: full,
            baseRev: kept[id]?.rev ?? 0,
        });
        signatures.set(id, { rid: link.recordId, signature, data: full });
    }
    if (!changes.length || !serverHasReports((await api.health()).version ?? '')) return 0;
    let pushed = 0;
    for (let from = 0; from < changes.length; from += 100) {
        const result = await api.postSync(token, changes.slice(from, from + 100));
        for (const done of result.applied) {
            const own = signatures.get(done.id);
            if (!own) continue;
            sent[own.rid] = own.signature;
            kept[done.id] = { rev: done.rev, data: own.data };
            pushed += 1;
        }
        // Another device wrote first: take its revision, send again next time.
        for (const conflict of result.conflicts) {
            if (conflict.server) kept[conflict.id] = { rev: conflict.server.rev, data: conflict.server.data ?? {} };
            else delete kept[conflict.id];
        }
    }
    return pushed;
}
