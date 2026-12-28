import { Injectable, Injector, inject } from '@angular/core';
import { XtreamStore } from '@iptvnator/portal/xtream/data-access/store';
import { StalkerStore } from '@iptvnator/portal/stalker/data-access/store';
import { yaiEpgBridge } from '@iptvnator/services';
import { resolveChannelEpgLookupKey } from '@iptvnator/m3u-state';
import type { Channel, Playlist } from '@iptvnator/shared/interfaces';

/**
 * Navi only: what the device knows about each account source, for the cabinet
 * (SYNC_API §17). Only data that is already loaded is counted — nothing is
 * downloaded for a report, and a source that was never opened says nothing new.
 */
export interface SourceStats {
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
    /** The playlist and guide already counted, so they are not counted again. */
    countedFor?: string;
}

type Kind = 'Channels' | 'Movies' | 'Series';

const STATS_KEY = 'yai.sourceStats.';
const SEEN_KEY = 'yai.sourceSeen.';
/** A catalogue larger than this is not compared: storage would overflow. */
const MAX_SEEN = 60_000;
const CHUNK = 2000;

export const IN_NAVI = typeof window !== 'undefined' && 'TvShell' in window;

@Injectable({ providedIn: 'root' })
export class YaiSourceReports {
    private readonly injector = inject(Injector);

    async collect(playlist: Playlist): Promise<SourceStats> {
        const stats = this.read(playlist._id);
        const updated = Number(playlist.updateDate) || Date.parse(playlist.importDate ?? '') || 0;
        if (playlist.portalUrl || playlist.macAddress) {
            await this.stalker(playlist, stats, updated);
        } else if (playlist.serverUrl) {
            this.xtream(playlist, stats, updated);
        } else {
            await this.m3u(playlist, stats, updated);
        }
        this.write(playlist._id, stats);
        return stats;
    }

    private async m3u(playlist: Playlist, stats: SourceStats, updated: number): Promise<void> {
        const channels = (playlist.playlist?.items ?? []) as Channel[];
        if (!channels.length) return;
        stats.playlistAt = updated || stats.playlistAt;
        stats.channels = channels.length;
        const urls = (playlist.epgUrls ?? []).map((url) => url.trim()).filter(Boolean);
        const bridge = yaiEpgBridge();
        const epgAt = urls.length && bridge?.getEpgProgramCoverage ? await this.epgUpdatedAt(urls) : 0;
        // A big playlist is walked only after a refresh, not at every sync.
        const countedFor = `${updated}|${channels.length}|${epgAt}`;
        if (stats.countedFor === countedFor) return;
        this.news(stats, 'Channels', channels.map((channel) => channel.name));
        if (!epgAt || !bridge?.getEpgProgramCoverage) {
            stats.countedFor = countedFor;
            return;
        }
        const keys = [...new Set(channels.map(resolveChannelEpgLookupKey).filter(Boolean))];
        const covered = new Set<string>();
        const now = Date.now();
        try {
            for (let from = 0; from < keys.length; from += CHUNK) {
                const found = await bridge.getEpgProgramCoverage({
                    channelIds: keys.slice(from, from + CHUNK),
                    fromMs: now,
                    toMs: now + 24 * 3600_000,
                    sourceUrls: urls,
                });
                for (const key of found) covered.add(key);
            }
        } catch {
            return;
        }
        stats.epgAt = epgAt;
        stats.withEpg = channels.filter((channel) => covered.has(resolveChannelEpgLookupKey(channel))).length;
        stats.noEpg = channels.length - stats.withEpg;
        stats.countedFor = countedFor;
    }

    private async stalker(playlist: Playlist, stats: SourceStats, updated: number): Promise<void> {
        const store = this.injector.get(StalkerStore);
        if (store.currentPlaylist()?._id !== playlist._id) return;
        const channels = store.itvFullChannelList();
        if (!channels.length) return;
        stats.playlistAt = updated || stats.playlistAt;
        stats.channels = channels.length;
        this.news(stats, 'Channels', channels.map((channel) => channel.name ?? channel.o_name));
        const guide = store.bulkItvEpgByChannel();
        if (!Object.keys(guide).length) return;
        const at = Number(localStorage.getItem(`yai-portal-guide-date:${playlist._id}`));
        if (at) stats.epgAt = at;
        stats.withEpg = channels.filter((channel) => guide[String(channel.id)]?.length).length;
        stats.noEpg = channels.length - stats.withEpg;
    }

    private xtream(playlist: Playlist, stats: SourceStats, updated: number): void {
        const store = this.injector.get(XtreamStore);
        if (store.playlistId() !== playlist._id) return;
        const live = store.liveStreams();
        const movies = store.vodStreams();
        const series = store.serialStreams();
        if (!live.length && !movies.length && !series.length) return;
        const names = (rows: readonly unknown[]) =>
            rows.map((row) => {
                const item = row as { name?: string; title?: string };
                return item.name ?? item.title;
            });
        stats.playlistAt = updated || stats.playlistAt;
        // A part that has not been read yet keeps its last known number.
        if (live.length) {
            stats.channels = live.length;
            this.news(stats, 'Channels', names(live));
        }
        if (movies.length) {
            stats.movies = movies.length;
            this.news(stats, 'Movies', names(movies));
        }
        if (series.length) {
            stats.series = series.length;
            this.news(stats, 'Series', names(series));
        }
    }

    /** Names that were not there at the last look. The first look is no news. */
    private news(stats: SourceStats, kind: Kind, names: readonly (string | undefined)[]): void {
        const key = `${SEEN_KEY}${stats.localId}.${kind}`;
        const current = new Map<string, string>();
        for (const name of names) {
            const clean = name?.trim();
            if (clean) current.set(hash(clean.toLowerCase()), clean);
        }
        if (!current.size || current.size > MAX_SEEN) return;
        const stored = localStorage.getItem(key);
        const seen = new Set(stored ? stored.split(' ') : []);
        const fresh = seen.size ? [...current].filter(([id]) => !seen.has(id)) : [];
        const next = [...current.keys()].join(' ');
        if (next !== stored) {
            try {
                localStorage.setItem(key, next);
            } catch {
                return;
            }
        }
        if (!fresh.length) return;
        const list = [...new Set(fresh.map(([, name]) => name.slice(0, 80)))].slice(0, 50);
        // A new refresh replaces the whole news, not only this kind.
        const now = Date.now();
        if (!stats.newAt || now - stats.newAt > 60_000) {
            delete stats.newChannels;
            delete stats.newMovies;
            delete stats.newSeries;
        }
        stats[`new${kind}`] = list;
        stats.newAt = now;
    }

    private async epgUpdatedAt(urls: string[]): Promise<number> {
        try {
            const response = await fetch('/api/epg/updatedAt', {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify([urls]),
            });
            return response.ok ? Number((await response.json()).result) || 0 : 0;
        } catch {
            return 0;
        }
    }

    private read(localId: string): SourceStats {
        try {
            const stored = JSON.parse(localStorage.getItem(STATS_KEY + localId) ?? '{}') as SourceStats;
            return { ...stored, localId };
        } catch {
            return { localId };
        }
    }

    private write(localId: string, stats: SourceStats): void {
        try {
            localStorage.setItem(STATS_KEY + localId, JSON.stringify(stats));
        } catch {
            // the report still goes out
        }
    }
}

/** FNV-1a, short enough to keep a whole catalogue in storage. */
function hash(value: string): string {
    let result = 0x811c9dc5;
    for (let index = 0; index < value.length; index += 1) {
        result = Math.imul(result ^ value.charCodeAt(index), 0x01000193);
    }
    return (result >>> 0).toString(36);
}
