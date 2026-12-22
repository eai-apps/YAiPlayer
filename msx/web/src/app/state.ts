import { M3uChannel } from "../data/m3u";
import { LocalSource } from "../account/records";
import { FavItem } from "../account/favorites";
import { mockChannels, mockMovies, mockSeries } from "../data/mock-catalog";

export interface Profile {
  id: string;
  name: string;
  pin: string;
  guest: boolean;
}

export interface SettingsState {
  lang: "ru" | "en" | "de";
  subtitleSize: number;
  buffer: number;
  hwAccel: boolean;
  tzShiftMin: number;
}

export interface AppState {
  token: string | null;
  login: string | null;
  dataKeyB64: string | null;
  profiles: Profile[];
  activeProfileId: string | null;
  sources: LocalSource[];
  channels: M3uChannel[];
  movies: any[];
  series: any[];
  favorites: FavItem[];
  folders: { id: string; name: string; keys: string[] }[];
  lastChannelUrl: string | null;
  lastChannelName: string | null;
  positions: { [url: string]: number };
  watched: { [id: string]: boolean };
  settings: SettingsState;
  guest: boolean;
}

var KEY = "yai.tv.state";

export function isDemo(): boolean {
  return typeof location !== "undefined" && /[?&](mock|e2e)=1/.test(location.search);
}

export function defaultState(): AppState {
  return {
    token: null,
    login: null,
    dataKeyB64: null,
    profiles: [
      { id: "guest", name: "Гость", pin: "", guest: true }
    ].concat(isDemo() ? [{ id: "family", name: "Семья", pin: "1234", guest: false }] : []),
    activeProfileId: null,
    sources: [],
    channels: [],
    movies: [],
    series: [],
    favorites: [],
    folders: [],
    lastChannelUrl: null,
    lastChannelName: null,
    positions: {},
    watched: {},
    settings: { lang: "ru", subtitleSize: 100, buffer: 20, hwAccel: true, tzShiftMin: 0 },
    guest: false
  };
}

export function loadState(): AppState {
  try {
    var raw = localStorage.getItem(KEY);
    if (!raw) return defaultState();
    var parsed = JSON.parse(raw);
    var base = defaultState();
    for (var k in parsed) if (Object.prototype.hasOwnProperty.call(parsed, k)) (base as any)[k] = parsed[k];
    if (!base.profiles || !base.profiles.length) base.profiles = defaultState().profiles;
    var hasFamily = false;
    for (var pi = 0; pi < base.profiles.length; pi++) if (base.profiles[pi].id === "family") hasFamily = true;
    if (!hasFamily && isDemo()) base.profiles.push({ id: "family", name: "Семья", pin: "1234", guest: false });
    return base;
  } catch (e) {
    return defaultState();
  }
}

export function saveState(state: AppState): void {
  try { localStorage.setItem(KEY, JSON.stringify(state)); } catch (e) { /* quota */ }
}

export function ensureDemo(state: AppState): void {
  if (!isDemo()) return;
  if (!state.channels.length) state.channels = mockChannels();
  if (!state.movies.length) state.movies = mockMovies();
  if (!state.series.length) state.series = mockSeries();
}
