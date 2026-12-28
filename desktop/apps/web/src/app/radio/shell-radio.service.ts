import { computed, Injectable, signal } from '@angular/core';

export interface RadioStation {
    id: string;
    name: string;
    url: string;
    picture: string;
    country: string;
    details: string;
}

export interface RadioCollection {
    id: string;
    name: string;
    stations: RadioStation[];
}

type Raw = Record<string, unknown>;

const FAVORITES_KEY = 'naviRadioFavorites';
const LAST_KEY = 'naviRadioLast';

function text(raw: Raw, key: string): string {
    const value = raw[key];
    return typeof value === 'string' ? value.trim() : '';
}

export function readStation(raw: Raw): RadioStation | null {
    const url = text(raw, 'url_resolved') || text(raw, 'url');
    const name = text(raw, 'name');
    if (!/^https?:\/\//.test(url) || !name) return null;
    const bitrate = Number(raw['bitrate']) || 0;
    const picture = text(raw, 'favicon');
    return {
        id: text(raw, 'stationuuid') || url,
        name,
        url,
        picture: /^https?:\/\//.test(picture) ? picture : '',
        country: text(raw, 'country'),
        details: [
            text(raw, 'country'),
            text(raw, 'codec'),
            bitrate ? `${bitrate} kbps` : '',
        ]
            .filter(Boolean)
            .join(' · '),
    };
}

/** One entry per name: Radio Browser lists the same station several times. */
export function readStations(list: unknown): RadioStation[] {
    if (!Array.isArray(list)) return [];
    const byName = new Map<string, RadioStation>();
    for (const raw of list as Raw[]) {
        const station = raw && typeof raw === 'object' ? readStation(raw) : null;
        const key = station?.name.toLowerCase().replace(/\s+/g, ' ');
        if (station && key && !byName.has(key)) byName.set(key, station);
    }
    return [...byName.values()].slice(0, 120);
}

function stored<T>(key: string, fallback: T): T {
    try {
        return (JSON.parse(localStorage.getItem(key) ?? 'null') as T) ?? fallback;
    } catch {
        return fallback;
    }
}

/** Radio of the Android shell: lists through the shell, sound in this page. It goes on while other sections are open. */
@Injectable({ providedIn: 'root' })
export class ShellRadioService {
    private readonly audio = new Audio();
    private list: RadioStation[] = [];

    readonly station = signal<RadioStation | null>(null);
    readonly state = signal<'idle' | 'loading' | 'playing' | 'paused' | 'failed'>('idle');
    readonly favorites = signal<RadioStation[]>(stored(FAVORITES_KEY, []));
    readonly favoriteIds = computed(() => new Set(this.favorites().map(({ id }) => id)));
    readonly last = stored<RadioStation | null>(LAST_KEY, null);

    constructor() {
        this.audio.preload = 'none';
        this.audio.addEventListener('playing', () => this.state.set('playing'));
        this.audio.addEventListener('waiting', () => this.state.set('loading'));
        this.audio.addEventListener('pause', () => {
            if (this.state() !== 'failed') this.state.set('paused');
        });
        this.audio.addEventListener('error', () => {
            if (this.audio.getAttribute('src')) this.state.set('failed');
        });
        // The full-screen player and the radio never sound together.
        window.addEventListener('yaiplayer:shell-play', () => this.stop());
    }

    play(station: RadioStation, list: readonly RadioStation[]): void {
        if (this.station()?.id === station.id && this.state() !== 'failed') {
            this.toggle();
            return;
        }
        this.list = [...list];
        this.station.set(station);
        this.state.set('loading');
        this.audio.src = station.url;
        this.audio.play().catch(() => this.failed());
        try {
            localStorage.setItem(LAST_KEY, JSON.stringify(station));
        } catch {
            // Not remembered.
        }
    }

    toggle(): void {
        const station = this.station();
        if (!station) return;
        if (this.state() === 'playing' || this.state() === 'loading') {
            this.audio.pause();
            this.state.set('paused');
            return;
        }
        // Live sound: go on from now, not from where it stopped.
        this.state.set('loading');
        this.audio.src = station.url;
        this.audio.play().catch(() => this.failed());
    }

    step(by: 1 | -1): void {
        const at = this.list.findIndex(({ id }) => id === this.station()?.id);
        const next = this.list[(at + by + this.list.length) % this.list.length];
        if (next) this.play(next, this.list);
    }

    stop(): void {
        this.audio.pause();
        this.audio.removeAttribute('src');
        this.audio.load();
        this.station.set(null);
        this.state.set('idle');
    }

    toggleFavorite(station: RadioStation): void {
        const next = this.favoriteIds().has(station.id)
            ? this.favorites().filter(({ id }) => id !== station.id)
            : [station, ...this.favorites()];
        this.favorites.set(next);
        try {
            localStorage.setItem(FAVORITES_KEY, JSON.stringify(next));
        } catch {
            // Kept until the app closes.
        }
    }

    async search(query: { tag?: string; name?: string; countrycode?: string }): Promise<RadioStation[]> {
        const params = new URLSearchParams(
            Object.entries(query).filter((entry): entry is [string, string] => !!entry[1])
        );
        return readStations(await this.load(`/api/radio/search?${params}`));
    }

    async collections(): Promise<RadioCollection[]> {
        const catalog = (await this.load('/api/radio/catalog')) as { curated?: Raw[] };
        return (catalog.curated ?? [])
            .map((raw) => ({
                id: text(raw, 'id'),
                name: [text(raw, 'emoji'), text(raw, 'name')].filter(Boolean).join(' '),
                stations: readStations(raw['stations']),
            }))
            .filter(({ stations }) => stations.length > 0);
    }

    private failed(): void {
        if (this.state() === 'loading') this.state.set('failed');
    }

    private async load(path: string): Promise<unknown> {
        const response = await fetch(path);
        if (!response.ok) throw new Error(`Radio: ${response.status}`);
        return response.json();
    }
}
