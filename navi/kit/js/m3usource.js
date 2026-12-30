// @ts-check
// An M3U playlist as a catalogue: the same questions js/api.js answers for
// an Xtream account — the account, the categories, the lists, a series'
// episodes, the programmes — answered from one downloaded file.
//
// The playlist is read once and kept in the cache for PLAYLIST_TTL, the
// channels, films and series in one row and each series' episodes in a row
// of their own, so that a provider's 286,000-line list (measured) is not
// downloaded again for every category and the episodes of 12,000 series
// are not held in memory to show one of them.
//
// What a row of the playlist becomes:
//  - a channel: k 0, played from its address (direct), its programmes from
//    the XMLTV guide (js/guide.js) through tvg-id or its name
//  - a film: k 1
//  - an episode: k 3, gathered under a series (k 2) by the name it shares
//    with the others, "Show S01 E02" (episodeOf in js/m3u.js)
// The category is group-title, as the provider's panel files them; the
// player splits "Sweden - News" into a group and a topic as it does an
// Xtream category name (js/library.js).
//
// An item's id is a hash of what names it in the list rather than of its
// address: a provider that puts a token in its addresses changes them every
// day, and favourites, history and resume points must still find the item.
// The address goes with the item and is brought up to date from the list
// when it is played (withCurrentAddress in js/app.js).
//
// A playlist can also be a file the viewer chooses (importPlaylistFile):
// read once, kept in the cache with no time limit, as there is nothing to
// download again, and chosen once more to bring it up to date. Another
// computer the account syncs to has no file: it says so (m3u.file.again).

import { spaced } from './name.js';
import { t } from './i18n.js';
import { cacheClear, cacheEntry, cacheGet, cachePutMany } from './db.js';
import { safeUrl, ApiError } from './api.js';
import { streamText } from './fetchtext.js';
import { M3uParser, classify, dividerTitle, episodeOf, extensionOf, isDivider, nameCode, shortHash, catchupAddress, xtreamPanel, fullerList } from './m3u.js';
import { XmltvGuide } from './guide.js';
import { filmsFromJson } from './filmlist.js';
import { releaseYear } from './mediafilters.js';
import { providerRating } from './rating.js';

export const PLAYLIST_TTL = 12 * 3600e3;
const TYPES = ['live', 'movie', 'series'];
// The titles a code in their names must have to make a group of its own.
const MIN_CODE_GROUP = 20;
// The channels two tags of a playlist must share to make one a topic of the other.
const MIN_TAG_TOPIC = 5;

/**
 * The catalogue a playlist's entries make: categories and items per type,
 * and each series' episodes. Pure, so that it can be checked without a
 * browser; `noGroup` names the category of rows that have none, and `only`
 * the kind of every row where the list is known to hold one kind alone.
 * @param {any[]} entries
 * @param {any} [header]
 * @param {string} [noGroup]
 * @param {'movie'|null} [only]
 */
export function buildCatalogue(entries, header = {}, noGroup = 'Other', only = null) {
  const kindOf = only ? () => only : classify;
  const cats = { live: new Map(), movie: new Map(), series: new Map() };
  const items = { live: [], movie: [], series: [] };
  const episodes = new Map();       // series id → episodes
  const seriesById = new Map();
  const ids = new Set();
  const unique = (base) => {
    let id = base;
    for (let n = 2; ids.has(id); n++) id = `${base}~${n}`;
    ids.add(id);
    return id;
  };
  const category = (type, group) => {
    // A list that files every channel writes "Undefined" for the ones it
    // has no group for: 1,548 channels of a public list stood under that
    // word, beside the "Other" of the rows with no group at all.
    const name = !group || /^undefined$/i.test(group) ? noGroup : group;
    let cat = cats[type].get(name);
    if (!cat) { cat = { id: shortHash(`${type}|${name}`), name }; cats[type].set(name, cat); }
    return cat.id;
  };
  // A group may be several tags joined by semicolons: "Animation;Kids",
  // "Classic;Comedy;Public;Series". They are a set, in alphabetical order,
  // not a path: a public list of 11,589 channels has 30 tags and wrote 188
  // such groups of them, each a row of the sidebar. The channel is filed
  // under every one of its tags, and within one tag under each of the
  // others, as the category "Animation - Kids": the form a provider writes
  // a country and its topic in, which buildGroups (js/library.js) makes a
  // group and its topic chip of. So "Animation" is one row with "Kids" and
  // "Comedy" to narrow it by, and "Kids" another with "Animation". Two
  // tags that only a few channels share are no topic: that list gave
  // "Culture" sixteen chips, nine of them of one or two channels, and
  // those channels stay with the tag's own. A semicolon that ends a
  // character reference ("News &amp; Sport") is not such a join.
  const tagsOf = (group) => (group.includes(';') && !/&#?\w+;/.test(group) ? [...new Set(group.split(';').map((tag) => tag.trim()).filter(Boolean))] : []);
  /** @type {Map<string, number>} */
  const pairs = new Map();
  for (const entry of entries) {
    const tags = entry.group ? tagsOf(entry.group) : [];
    if (tags.length < 2) continue;
    const type = kindOf(entry);
    for (const tag of tags) for (const other of tags) if (tag !== other) pairs.set(`${type}|${tag}|${other}`, (pairs.get(`${type}|${tag}|${other}`) || 0) + 1);
  }
  const categories = (type, group) => {
    const tags = tagsOf(group);
    if (tags.length < 2) return [category(type, tags[0] ?? group)];
    return tags.flatMap((tag) => {
      const shared = tags.filter((other) => other !== tag && (pairs.get(`${type}|${tag}|${other}`) || 0) >= MIN_TAG_TOPIC);
      return shared.length ? shared.map((other) => category(type, `${tag} - ${other}`)) : [category(type, tag)];
    });
  };
  let num = 0;
  // A playlist with no groups at all may still have its sections: an Xtream
  // panel's plain list (get.php?type=m3u) writes "===== Sweden =====" rows
  // before each category's channels and no group-title, and every channel
  // of it fell into one "Other" while the same account through its API had
  // its countries. The rows under a heading are its group then. A list that
  // names its groups keeps them, headings or not. The ids are made of the
  // entry's own group, as before, so that favourites and history stay.
  // A heading is of the kind of the first row under it: the panel writes
  // the films and series after the channels with no heading of their own,
  // and every film took the last country of the channels.
  const sections = !entries.some((entry) => entry.group);
  // Films and series with neither a group nor a heading are grouped by the
  // code in their titles (nameCode), as the same panel's own categories
  // are by language and country: a code that a score of titles share is
  // a group, a stray one ("CSI: Vegas") is not. A series counts once,
  // however many episodes it has.
  /** @type {Map<string, Set<string>>} */
  const codes = new Map();
  if (sections) {
    for (const entry of entries) {
      if (isDivider(entry.name)) continue;
      const code = nameCode(entry.name);
      if (!code) continue;
      const type = kindOf(entry);
      const key = `${type}|${code}`;
      if (!codes.has(key)) codes.set(key, new Set());
      /** @type {Set<string>} */ (codes.get(key)).add(type === 'series' ? (episodeOf(entry.name)?.series || entry.name) : entry.name);
    }
  }
  const codeGroup = (type, name) => {
    const code = nameCode(name);
    return code && (codes.get(`${type}|${code}`)?.size || 0) >= MIN_CODE_GROUP ? code : '';
  };
  let section = '';
  let sectionType = null;
  for (const entry of entries) {
    if (isDivider(entry.name)) { section = dividerTitle(entry.name); sectionType = null; continue; }
    const a = entry.attrs || {};
    const type = kindOf(entry);
    sectionType ??= type;
    const group = entry.group || (sections ? (type === sectionType && section) || (type !== 'live' && codeGroup(type, entry.name)) || '' : '');
    const logo = safeUrl(a['tvg-logo'] || a.logo || '');
    if (type === 'live') {
      num++;
      const item = {
        id: unique(shortHash(`l|${a['tvg-id'] || ''}|${entry.name}|${entry.group}`)),
        k: 0,
        n: spaced(entry.name),
        logo,
        cats: categories('live', group),
        // Every channel is worth asking the guide about: one with no tvg-id
        // may still be found there by its name.
        epgId: a['tvg-id'] || a['tvg-name'] || entry.name,
        direct: entry.url,
        num: Number(a['tvg-chno']) || num,
      };
      if (a['tvg-name'] && a['tvg-name'] !== entry.name) item.tvgName = a['tvg-name'];
      if (a['tvg-shift']) item.shift = Number(a['tvg-shift']) || 0;
      // timeshift and tvg-rec, the days alone, are older than catchup and
      // mean the utc and lutc of "shift".
      const mode = (a.catchup || a['catchup-type'] || header.catchup || (a.timeshift || a['tvg-rec'] ? 'shift' : '')).toLowerCase();
      const days = Number(a['catchup-days'] || a.timeshift || a['tvg-rec'] || header.catchupDays) || 0;
      if (mode && days > 0) {
        item.archive = days;
        item.cu = { mode, source: a['catchup-source'] || header.catchupSource || '' };
        // A way that no address can be made of is no archive: the guide
        // offered the past programmes and each press said there was none.
        if (!catchupAddress(item, Date.now() - 7200e3, Date.now() - 3600e3, Date.now(), 'http://a/')) { item.archive = 0; delete item.cu; }
      } else item.archive = 0;
      if (entry.headers) item.headers = entry.headers;
      items.live.push(item);
    } else if (type === 'movie') {
      items.movie.push({
        id: unique(shortHash(`m|${entry.name}|${entry.group}`)),
        k: 1,
        n: spaced(entry.name),
        logo,
        cats: categories('movie', group),
        ext: extensionOf(entry.url) || 'mp4',
        durationSec: entry.duration > 0 ? Math.round(entry.duration) : 0,
        year: releaseYear('', entry.name),
        genre: '',
        rating: providerRating({}),
        ratingScale: 10,
        direct: entry.url,
        num: 0,
        ...(entry.headers ? { headers: entry.headers } : {}),
      });
    } else {
      const ep = episodeOf(entry.name) || { series: entry.name, season: 0, episode: 0, title: '' };
      const seriesKey = `s|${ep.series}|${entry.group}`;
      let series = seriesById.get(seriesKey);
      if (!series) {
        series = {
          id: unique(shortHash(seriesKey)),
          k: 2,
          n: ep.series,
          logo,
          cats: categories('series', group),
          plot: '',
          genre: '',
          rating: providerRating({}),
          ratingScale: 10,
          year: releaseYear('', ep.series),
          num: 0,
        };
        seriesById.set(seriesKey, series);
        items.series.push(series);
        episodes.set(series.id, []);
      }
      // The cover is the first one any episode carries.
      if (!series.logo && logo) series.logo = logo;
      const list = episodes.get(series.id);
      list.push({
        id: shortHash(`e|${series.id}|${ep.season}|${ep.episode}|${entry.name}`),
        k: 3,
        n: ep.title || (ep.episode ? t('api.episode', { number: ep.episode }) : entry.name),
        season: ep.season,
        episode: ep.episode || list.length + 1,
        ext: extensionOf(entry.url) || 'mp4',
        logo,
        plot: '',
        durationSec: entry.duration > 0 ? Math.round(entry.duration) : 0,
        airDate: '',
        video: null,
        audio: null,
        bitrate: 0,
        direct: entry.url,
        ...(entry.headers ? { headers: entry.headers } : {}),
      });
    }
  }
  for (const list of episodes.values()) list.sort((a, b) => a.season - b.season || a.episode - b.episode);
  return {
    categories: Object.fromEntries(TYPES.map((type) => [type, [...cats[type].values()]])),
    items,
    episodes,
  };
}

/**
 * What a cached catalogue was read from: the address, or the file's account.
 * @param {{ url?: string, fileId?: string }} config
 */
const sourceOf = (config) => (config.fileId ? `file:${config.fileId}` : config.url);

/**
 * A playlist read through `read` (which hands its text on piece by piece),
 * made into a catalogue and put in the cache under `scope`.
 * @param {string} source the address, or file:<id>
 * @param {string} scope
 * @param {(onText: (text: string) => void) => Promise<unknown>} read
 */
async function readPlaylist(source, scope, read) {
  const entries = [];
  // A file has no address of its own for relative entries to start from.
  const parser = new M3uParser(source.startsWith('file:') ? '' : source, (entry) => entries.push(entry));
  let sawText = false;
  await read((text) => { if (text) sawText = true; parser.push(text); });
  const { header } = parser.end();
  if (!entries.length) {
    if (header.skipped.count) throw new ApiError('format', t('m3u.skipped.all', { kinds: header.skipped.kinds.join(', ') }));
    // A page of HTML, a JSON error, an empty answer: not a playlist.
    throw new ApiError('format', t(sawText ? 'm3u.notplaylist' : 'm3u.empty'));
  }
  const built = buildCatalogue(entries, header, t('m3u.nogroup'));
  const value = {
    url: source,
    categories: built.categories,
    items: built.items,
    guides: header.guides,
    skipped: header.skipped,
    // The Xtream server behind a panel's list, offered as an account of
    // its own (js/accountsui.js): its categories, covers and guide are the
    // server's, and a list without groups has none of them.
    xtream: xtreamPanel(entries.map((entry) => entry.url)),
  };
  const rows = [...built.episodes].map(([id, list]) => [`${scope}m3u:eps:${id}`, list]);
  rows.push([`${scope}m3u:catalogue`, value]);
  // The episodes stay in memory only if the cache would not take them.
  const episodes = (await cachePutMany(rows)) ? null : built.episodes;
  return { value, episodes };
}

/**
 * A playlist file the viewer chose, read into the cache of the account it
 * belongs to (scope, the account's key and "|"), gunzipped when it is gzip.
 * Returns how many channels, films and series it holds; throws the same
 * errors as a downloaded playlist when it is none.
 * @param {Blob} file
 * @param {{ fileId: string }} config
 * @param {string} scope
 */
export async function importPlaylistFile(file, config, scope) {
  const head = new Uint8Array(await file.slice(0, 2).arrayBuffer());
  const gzip = head[0] === 0x1f && head[1] === 0x8b;
  const { value, episodes } = await readPlaylist(sourceOf(config), scope, async (onText) => {
    let stream = file.stream();
    if (gzip) stream = stream.pipeThrough(new DecompressionStream('gzip'));
    const reader = stream.pipeThrough(new TextDecoderStream()).getReader();
    try {
      for (;;) {
        const { done, value: text } = await reader.read();
        if (done) return;
        onText(text);
      }
    } catch { throw new ApiError('format', t('m3u.notplaylist')); }
  });
  // What would not fit in the cache is lost with the page: the file is
  // read again from the start the next time, so it has to fit.
  if (episodes) throw new ApiError('format', t('m3u.file.toolarge'));
  return { live: value.items.live.length, movie: value.items.movie.length, series: value.items.series.length };
}

/**
 * The films of an address of their own (js/filmlist.js), as the cache keeps
 * them: an M3U playlist of films, or a JSON list, told apart by the first
 * character, as servers send either under any name and type.
 * @param {string} url
 * @param {(onText: (text: string) => void) => Promise<unknown>} read
 */
async function readFilms(url, read) {
  /** @type {string[]} */
  const pieces = [];
  await read((piece) => { pieces.push(piece); });
  const text = pieces.join('').replace(/^\uFEFF/, '').trimStart();
  if (text[0] === '{' || text[0] === '[') {
    let data = null;
    try { data = JSON.parse(text); } catch { /* cut short, or no JSON after all */ }
    const films = filmsFromJson(data, url, t('m3u.nogroup'));
    if (films) return { url, ...films };
  } else {
    const entries = [];
    const parser = new M3uParser(url, (entry) => entries.push(entry));
    parser.push(text);
    const { header } = parser.end();
    if (entries.length) {
      const built = buildCatalogue(entries, header, t('m3u.nogroup'), 'movie');
      return { url, categories: built.categories.movie, items: built.items.movie, about: {} };
    }
  }
  throw new ApiError('format', t('m3u.movies.failed'));
}

export class M3uSource {
  /**
   * @param {{ url: string, epgUrl?: string, moviesUrl?: string, file?: string, fileId?: string }} config
   * @param {string} scope the cache prefix: the account's key and "|"
   */
  constructor(config, scope = '') {
    this.config = config;
    this.scope = scope;
    this.catalogue = null;     // { categories, items, guides, at }
    this.loading = null;
    this.guide = null;
    // Set by the caller for the download's progress: (received, total).
    this.onProgress = null;
  }

  /**
   * The playlist, from the cache or downloaded. Shared by concurrent callers.
   * @param {{signal?: AbortSignal, force?: boolean}} [options]
   */
  load({ signal, force = false } = {}) {
    if (this.catalogue && !force) return Promise.resolve(this.catalogue);
    if (!this.loading) {
      // Asked for beside the playlist, which may be another server's.
      const films = this.fetchFilms({ signal, force });
      films.catch(() => {});               // the playlist may fail first
      this.loading = this.fetchCatalogue({ signal, force, films }).finally(() => { this.loading = null; });
    }
    return this.loading;
  }

  /**
   * The films of the account's own address for them, or null when it has
   * none. One that fails must not take the channels with it: the copy in
   * the cache stands in, whatever its age, and without one the account
   * says that the films are missing (filmsFailed).
   */
  async fetchFilms({ signal, force }) {
    const url = this.config.moviesUrl || '';
    this.filmsFailed = false;
    const key = `${this.scope}m3u:films`;
    const kept = await cacheEntry(key);
    const ours = kept && kept.value.url === url;
    // Another address than the last time, or the first one, whether from the
    // form or from another computer: the account is the same, and the lists
    // of films the library has cached under it (js/library.js) are not.
    if ((kept?.value.url || '') !== url) {
      for (const list of ['cats:movie', 'full:movie', 'm3u:films']) await cacheClear(this.scope + list);
    }
    if (!url) return null;
    if (ours && !force && Date.now() - kept.at < PLAYLIST_TTL) return kept.value;
    try {
      const films = await readFilms(url, (onText) => streamText(url, { signal, onText }));
      await cachePutMany([[key, films]]);
      return films;
    } catch (err) {
      if (signal?.aborted) throw err;
      console.warn('[iptv] the film list:', err.message);
      if (ours) return kept.value;
      this.filmsFailed = true;
      return null;
    }
  }

  /** Whether a type's lists lack something that may be there the next time: not to be cached. */
  partial(type) { return type === 'movie' && Boolean(this.filmsFailed); }

  async fetchCatalogue({ signal, force, films }) {
    const key = `${this.scope}m3u:catalogue`;
    const source = sourceOf(this.config);
    if (this.config.fileId) {
      // A file is not downloaded again: force reads the cache once more.
      const cached = await cacheEntry(key);
      if (!cached || cached.value.url !== source) throw new ApiError('format', t('m3u.file.again', { name: this.config.file }));
      this.useCatalogue(cached.value, cached.at, await films);
      return this.catalogue;
    }
    if (!force) {
      const cached = await cacheEntry(key, PLAYLIST_TTL);
      if (cached && cached.value.url === source) {
        this.useCatalogue(cached.value, cached.at, await films);
        return this.catalogue;
      }
    }
    const read = (address) => readPlaylist(source, this.scope, (onText) => streamText(address, {
      signal,
      onProgress: this.onProgress,
      onText,
    }));
    // A panel's plain list (type=m3u) has no covers, groups or guide ids:
    // a viewer with such an address saw films without pictures and could
    // not tell why. The fuller list of the same address is asked for in
    // its place, and the address as it was given when the panel has none.
    const fuller = fullerList(this.config.url);
    let made = null;
    if (fuller) made = await read(fuller).catch((err) => { if (signal?.aborted) throw err; return null; });
    const { value, episodes } = made || await read(this.config.url);
    this.episodes = episodes;
    this.useCatalogue(value, Date.now(), await films);
    return this.catalogue;
  }

  useCatalogue(value, at, films = null) {
    this.catalogue = { ...value, at };
    this.about = films?.about || {};
    if (films) {
      this.catalogue.categories = { ...value.categories, movie: [...value.categories.movie, ...films.categories] };
      this.catalogue.items = { ...value.items, movie: [...value.items.movie, ...films.items] };
    }
    this.byId = null;
    const urls = this.config.epgUrl ? [this.config.epgUrl] : value.guides || [];
    if (!this.guide || this.guide.urls.join() !== urls.join()) {
      this.guide = new XmltvGuide(urls, this.scope, [navigator.language || 'en', 'en']);
    }
  }

  /**
   * The playlist downloaded again, and the guide with it.
   * @param {import('./api.js').RequestOptions} [options]
   */
  async reload({ signal } = {}) {
    this.episodes = null;
    await this.load({ signal, force: true });
    if (this.guide?.available) this.guide.ready({ force: true }).catch(() => {});
  }

  /**
   * The account: a playlist has no subscription to describe, only what it holds.
   * @param {import('./api.js').RequestOptions} [options]
   */
  async account({ signal } = {}) {
    const c = await this.load({ signal });
    return {
      kind: 'm3u',
      status: 'Active',
      trial: false,
      expiresAt: null,
      createdAt: null,
      maxConnections: null,
      activeConnections: 0,
      outputFormats: [],
      serverTimezone: null,
      serverTimeOffsetMs: 0,
      serverUtcOffsetMs: 0,
      serverZone: null,
      counts: { live: c.items.live.length, movie: c.items.movie.length, series: c.items.series.length },
      guide: this.guide?.available ? this.guide.urls : [],
      loadedAt: c.at,
    };
  }

  /**
   * @param {string} type
   * @param {import('./api.js').RequestOptions} [options]
   */
  async categories(type, { signal } = {}) {
    const c = await this.load({ signal });
    return c.categories[type].map((cat) => ({ ...cat }));
  }

  /**
   * @param {string} type
   * @param {string|null} categoryId
   * @param {import('./api.js').StreamOptions} [options]
   */
  async streams(type, categoryId, { signal, onProgress } = {}) {
    const c = await this.load({ signal });
    const list = c.items[type];
    if (onProgress) onProgress(1, 1);
    // Copies: the library writes logos and details onto its items.
    return (categoryId ? list.filter((it) => it.cats.includes(categoryId)) : list).map((it) => ({ ...it }));
  }

  /**
   * @param {string|number} seriesId
   * @param {import('./api.js').RequestOptions} [options]
   */
  async seriesInfo(seriesId, { signal } = {}) {
    const c = await this.load({ signal });
    const series = c.items.series.find((s) => s.id === seriesId);
    const episodes = this.episodes?.get(seriesId) || (await cacheGet(`${this.scope}m3u:eps:${seriesId}`)) || [];
    return {
      plot: '', cast: '', director: '', genre: '', releaseDate: '',
      cover: series?.logo || null,
      rating: providerRating({}),
      ratingScale: 10,
      episodes: episodes.map((ep) => ({ ...ep })),
    };
  }

  /**
   * @param {string|number} vodId
   * @param {import('./api.js').RequestOptions} [options]
   */
  async vodInfo(vodId, { signal } = {}) {
    const c = await this.load({ signal });
    const movie = c.items.movie.find((m) => m.id === vodId);
    return {
      plot: '', cast: '', director: '', genre: '', releaseDate: '',
      ...this.about?.[vodId],
      cover: movie?.logo || null,
      rating: movie?.rating || providerRating({}),
      ratingScale: 10,
      durationSec: movie?.durationSec || 0,
      ext: movie?.ext || null,
      video: null,
      audio: null,
      bitrate: 0,
    };
  }

  channel(streamId) {
    if (!this.catalogue) return null;
    if (!this.byId) this.byId = new Map(this.catalogue.items.live.map((it) => [it.id, it]));
    return this.byId.get(String(streamId)) || null;
  }

  /**
   * @param {string|number} streamId
   * @param {import('./api.js').RequestOptions} [options]
   */
  async programmesOf(streamId, { signal } = {}) {
    await this.load({ signal });
    const item = this.channel(streamId);
    if (!item || !this.guide?.available) return [];
    const list = await this.guide.programmes(item, { signal });
    return list.map((p) => ({ id: String(p.start), title: p.title, description: p.description, start: p.start, stop: p.stop }));
  }

  /**
   * The programmes from the one on now on, as many as asked for.
   * @param {string|number} streamId
   * @param {number} [limit]
   * @param {import('./api.js').RequestOptions} [options]
   */
  async shortEpg(streamId, limit = 4, { signal } = {}) {
    const now = Date.now();
    return (await this.programmesOf(streamId, { signal })).filter((p) => p.stop > now).slice(0, limit);
  }

  /**
   * @param {string|number} streamId
   * @param {import('./api.js').RequestOptions} [options]
   */
  async fullEpg(streamId, { signal } = {}) {
    return this.programmesOf(streamId, { signal });
  }

  /** A programme's address in the channel's archive, or null. */
  catchupUrl(item, startMs, minutes, catchupId = '') {
    return catchupAddress(item, startMs, startMs + minutes * 60000, Date.now(), catchupId);
  }
}
