// @ts-check
// Laiska datakerros.
//
// Principle: load as little as possible, as late as possible.
//   1. The categories are always fetched (43 kB for all three types).
//   2. Clicking a category fetches only its contents (~2 kB).
//   3. A type's whole list (0.6–2.9 MB) is fetched only when it is really
//      needed: on search or on the "All" selection. After that everything
//      is in memory and searching is instant.
// The whole list is stored in IndexedDB; per-category results are kept in
// memory only, because they are cheap to fetch again and then cannot hang
// around stale.

import { cacheGet, cacheEntry, cachePut, cacheClear } from './db.js';
import { localeTag } from './i18n.js';
import { channelLogo } from './logos.js';
import { internationalChannels } from './international.js';
import { groupLabels, topicName } from './grouplabel.js';
import { presentGroup } from './display.js';
import { labelCodes, searchKey, searchTerms } from './name.js';

/** @typedef {import('./api.js').CatalogueType} CatalogueType */
/** @typedef {import('./api.js').CatalogueItem} CatalogueItem */
/** @typedef {import('./api.js').Category} Category */
/** @typedef {import('./api.js').RequestOptions} RequestOptions */
/** @typedef {import('./api.js').StreamOptions} StreamOptions */

/**
 * What the library asks of a provider kind: js/api.js's XtreamApi, and the
 * M3U and Stalker sources that answer the same questions. reload() is a
 * playlist's: one file behind every list, downloaded again on Refresh.
 * @typedef {object} Provider
 * @property {(type: CatalogueType, options?: RequestOptions) => Promise<Category[]>} categories
 * @property {(type: CatalogueType, categoryId: string|null, options?: StreamOptions) => Promise<CatalogueItem[]>} streams
 * @property {(seriesId: string, options?: RequestOptions) => Promise<any>} seriesInfo
 * @property {(vodId: string, options?: RequestOptions) => Promise<any>} vodInfo
 * @property {(options?: RequestOptions) => Promise<unknown>} [reload]
 * @property {(type: CatalogueType) => boolean} [partial] whether the type's lists are incomplete for now, and not to be cached
 */

/**
 * A row of the category column: the provider's categories that share a
 * country or a subject, each with the topic after the dash (sub), see
 * buildGroups().
 * @typedef {{ name: string, cats: { id: string, name: string, sub: string|null }[] }} Group
 */

/**
 * One value per catalogue type.
 * @template V
 * @typedef {{ live: V, movie: V, series: V }} PerType
 */

/** @type {CatalogueType[]} */
export const TYPES = ['live', 'movie', 'series'];

// Every list in alphabetical order. The provider's own order is arbitrary —
// channels included, where it varies from one category to the next — and
// browsing a long list needs a predictable order.
//
// Built on demand: the language can change mid-session, and alphabetical
// order is a matter of language. A new Collator per call would be
// measurable load on a list of 55,000 names, so one is made per tag.
/** @type {string|null} */
let collatorTag = null;
/** @type {Intl.Collator|null} */
let collatorInstance = null;
/** @returns {Intl.Collator} */
function collator() {
  if (collatorTag !== localeTag()) {
    collatorTag = localeTag();
    collatorInstance = new Intl.Collator(collatorTag, { numeric: true, sensitivity: 'base' });
  }
  return collatorInstance;
}

// Punctuation at the start of a name ("|FI| Title", "- Title") is not a
// letter and must therefore not decide a place in the list.
const LEADING_JUNK = /^[^\p{L}\p{N}]+/u;

/**
 * @param {string} name
 * @returns {string}
 */
function sortKey(name) {
  return String(name || '').replace(LEADING_JUNK, '').trim();
}

/**
 * Returns a new, sorted array — the original is left alone, because the
 * same array is shared with several views.
 *
 * @template {{n: string}} T
 * @param {T[]} items
 * @param {((name: string, item: T) => string)|null} [label] what to sort by, when the
 *        visible name is something other than item.n (see name.js).
 * @returns {T[]}
 */
export function sortItems(items, label) {
  if (!items || items.length < 2) return items;
  const compare = collator();
  // The label is handed the item as well as its name: a name's tidy form
  // can depend on where the item is filed (js/name.js, searchNameCleaner).
  /** @type {[string, number, T][]} */
  const keyed = items.map((item, i) => [sortKey(label ? label(item.n, item) : item.n), i, item]);
  keyed.sort((a, b) => compare.compare(a[0], b[0]) || a[1] - b[1]);
  return keyed.map((entry) => entry[2]);
}

const TTL = {
  categories: 24 * 3600e3,
  full: 6 * 3600e3,
  seriesInfo: 24 * 3600e3,
  // A film's details (its length above all, which the length filter reads
  // a film a request) hardly ever change: a season's worth of days spares
  // the provider those requests. The series' keep a day for new episodes.
  vodInfo: 90 * 24 * 3600e3,
};

/**
 * How long a cached row of the library's is good for, by its key — or null
 * for a key that is not the library's. For db.js's cachePurge(): a row past
 * its time is never read again, since every read asks for a fresher one.
 * @param {unknown} key
 * @returns {number|null} milliseconds
 */
export function cacheTtl(key) {
  const name = String(key).slice(String(key).indexOf('|') + 1);
  if (name.startsWith('cats:')) return TTL.categories;
  if (name.startsWith('full:')) return TTL.full;
  if (name.startsWith('series:')) return TTL.seriesInfo;
  if (name.startsWith('vod:')) return TTL.vodInfo;
  // An M3U playlist's rows and its guide's (js/m3usource.js, js/guide.js):
  // read as stale after twelve hours, gone after a day.
  if (name.startsWith('m3u:') || name.startsWith('xmltv:')) return 24 * 3600e3;
  return null;
}

export class Library {
  /**
   * @param {string} [account] the account the catalogue is cached under,
   *        see accountKey() in js/config.js. A request still running for the
   *        previous account, or another tab on another account, writes
   *        under its own name and cannot hand this one its lists.
   * @param {Provider} api
   */
  constructor(api, account = '') {
    this.api = api;
    this.scope = account ? `${account}|` : '';
    /** @type {PerType<Category[]>} */
    this.categories = { live: [], movie: [], series: [] };
    /** @type {PerType<Group[]>} */
    this.groups = { live: [], movie: [], series: [] };
    /** @type {Partial<PerType<Map<string, string>>>} */
    this.labels = {};
    /** @type {string|null} */
    this.labelTag = null;
    /** @type {PerType<CatalogueItem[]|null>} */
    this.full = { live: null, movie: null, series: null };
    /** @type {PerType<string[]|null>} */
    this.keys = { live: null, movie: null, series: null };
    /** @type {PerType<number|null>} */
    this.fullAt = { live: null, movie: null, series: null };
    /** @type {number|null} */
    this.categoriesAt = null;        // when the oldest of the categories was fetched
    /** @type {number|null} */
    this.listsAt = null;             // when the oldest list in byCategory was fetched
    /** @type {Map<string, string[]>} */
    this.catCodes = new Map();       // category id → the country codes it names
    /** @type {Set<string>|null} */
    this.globalIds = null;           // the international channels' ids, see international()
    /** @type {Map<string, CatalogueItem[]>} */
    this.byCategory = new Map();     // "live:3" → items (in memory)
    /** @type {Map<string, Promise<any>>} */
    this.pending = new Map();        // concurrent calls share one promise
    /** @type {Map<string, any>} */
    this.details = new Map();        // extra details for a series/movie
    /** @type {{ item: CatalogueItem, onUpdate: (id: string, info: any) => void }[]} */
    this.movieQueue = [];
    this.movieWorkers = 0;
    /** @type {Set<string>} */
    this.movieAttempts = new Set();
    this.movieLooked = new Set();    // looked up in the cache only (All), see warmMovieDurations

    /** @type {(() => void) | null} called when the last film's details being read have arrived */
    this.onMoviesIdle = null;
  }

  /* ------------------------------------------------------------ categories */

  /**
   * @param {{ force?: boolean, signal?: AbortSignal }} [options]
   * @returns {Promise<PerType<Category[]>>}
   */
  async loadCategories({ force = false, signal } = {}) {
    // A portal whose channel list fails still shows its films and series.
    const portal = Boolean(this.api.showsInFilms);
    let failed = null;
    const times = await Promise.all(TYPES.map(async (type) => {
      const key = `${this.scope}${portal ? 'cats2' : 'cats'}:${type}`;
      if (!force) {
        const cached = await cacheEntry(key, TTL.categories);
        if (cached) { this.categories[type] = cached.value; return cached.at; }
      }
      let cats;
      try { cats = await this.api.categories(type, { signal }); } catch (err) {
        if (!portal || type !== 'live' || err?.name === 'AbortError' || err?.kind === 'auth') throw err;
        console.warn('[iptv] the portal channel groups failed', err);
        failed = err;
        this.categories[type] = [];
        return Date.now();
      }
      this.categories[type] = cats;
      if (!this.api.partial?.(type)) await cachePut(key, cats);
      return Date.now();
    }));
    if (failed && !this.categories.movie.length && !this.categories.series.length) throw failed;
    this.categoriesAt = Math.min(...times);
    for (const type of TYPES) this.groups[type] = buildGroups(this.categories[type]);
    this.sortGroups();
    // The channel logos need to know which country a channel belongs to,
    // and the column it is filed under is where that is written down. The
    // group's name rather than the category's: it is the category name
    // with the topic and the repeated prefix already off it, so "Finland"
    // is what is read and not "Live: Finland - Sport".
    this.catCodes = new Map();
    for (const group of this.groups.live) {
      const codes = labelCodes(group.name);
      if (codes.length) for (const cat of group.cats) this.catCodes.set(cat.id, codes);
    }
    this.globalIds = null;
    return this.categories;
  }

  /**
   * @param {CatalogueType} type
   * @param {string} id
   * @returns {string}
   */
  categoryName(type, id) {
    const hit = this.categories[type].find((c) => c.id === id);
    return hit ? hit.name : id;
  }

  /**
   * A category as the sidebar says it: its group's label, and its topic
   * after it ("Suomi › Viaplay"). For the lines that name where a title or
   * a channel is filed, which used to give the provider's own string.
   * @param {CatalogueType} type
   * @param {string} id
   * @returns {string}
   */
  categoryLabel(type, id) {
    for (const group of this.groups[type] || []) {
      const cat = group.cats.find((c) => c.id === id);
      if (!cat) continue;
      const topic = cat.sub ? topicName(cat.sub, type, localeTag()) : '';
      return topic ? `${this.label(type, group.name)} › ${topic}` : this.label(type, group.name);
    }
    return presentGroup(this.categoryName(type, id), type);
  }

  /**
   * A group's name as it is shown: a country or a language in the language
   * of the interface ("FI" and "Finland" are "Suomi"; js/grouplabel.js),
   * anything else as the provider wrote it, tidied (js/display.js). The name itself stays what
   * the group is found, starred and filtered by.
   * @param {CatalogueType} type
   * @param {string} name
   * @returns {string}
   */
  label(type, name) {
    if (this.labelTag !== localeTag()) { this.labelTag = localeTag(); this.labels = {}; }
    const labels = this.labels[type] || (this.labels[type] = groupLabels(this.groups[type] || [], this.labelTag));
    return labels.get(name) || presentGroup(name, type);
  }

  /**
   * The groups in the alphabetical order of what they are shown as, in
   * place: after the categories load and after the language changes.
   */
  sortGroups() {
    this.labels = {};
    for (const type of TYPES) {
      this.groups[type].sort((a, b) => collator().compare(this.label(type, a.name), this.label(type, b.name)));
    }
  }

  /**
   * A group's description, found by name.
   * @param {CatalogueType} type
   * @param {string} name
   * @returns {Group|null}
   */
  group(type, name) {
    return this.groups[type].find((g) => g.name === name) || null;
  }

  /**
   * One group's entire contents (e.g. "Sweden"): the channels of all its
   * sub-categories as a single list. Fetched once, after which switching
   * between sub-categories is pure filtering in memory.
   * @param {CatalogueType} type
   * @param {string} groupName
   * @param {StreamOptions} [options]
   * @returns {Promise<CatalogueItem[]>}
   */
  async groupItems(type, groupName, { onProgress, signal } = {}) {
    const group = this.group(type, groupName);
    if (!group) return [];
    if (this.full[type]) {
      const ids = new Set(group.cats.map((c) => c.id));
      return this.full[type].filter((it) => it.cats.some((c) => ids.has(c)));
    }
    const key = `group:${type}:${groupName}`;
    const hit = this.byCategory.get(key);
    if (hit) return hit;
    return this.share(key, async () => {
      const at = Date.now();
      const items = await this.fetchCategories(type, group.cats.map((c) => c.id), onProgress, signal);
      // An empty answer is not kept: a group whose list came back empty
      // once — measured in Orion on a first open, with a playlist of 31,000
      // channels — stayed empty until the whole list was loaded.
      if (items.length) this.keepList(key, items, at);
      return items;
    });
  }

  /**
   * Fetches the categories concurrently but assembles the result in
   * category order, so that de-duplication does not depend on the order the
   * answers happen to arrive in. Finally the whole set is sorted.
   * @param {CatalogueType} type
   * @param {string[]} categoryIds
   * @param {((done: number, total: number) => void)|undefined} onProgress counts categories, not bytes
   * @param {AbortSignal|undefined} signal
   * @returns {Promise<CatalogueItem[]>}
   */
  async fetchCategories(type, categoryIds, onProgress, signal) {
    const results = new Array(categoryIds.length);
    let next = 0;
    let done = 0;
    const worker = async () => {
      for (;;) {
        const index = next++;
        if (index >= categoryIds.length) return;
        results[index] = this.withLogos(type, await this.api.streams(type, categoryIds[index], { signal }));
        done++;
        if (onProgress) onProgress(done, categoryIds.length);
      }
    };
    await Promise.all(Array.from({ length: Math.min(8, categoryIds.length) }, worker));

    const seen = new Set();
    /** @type {CatalogueItem[]} */
    const out = [];
    for (const items of results) {
      for (const item of items || []) {
        if (seen.has(item.id)) continue;
        seen.add(item.id);
        out.push(item);
      }
    }
    return sortItems(out);
  }

  /**
   * Per-group counts — known only once the whole list has been fetched.
   * @param {CatalogueType} type
   * @returns {Map<string, number>|null}
   */
  groupCounts(type) {
    const items = this.full[type];
    if (!items) return null;
    const groupOf = new Map(this.groups[type].flatMap((group) => group.cats.map((cat) => [cat.id, group.name])));
    const out = new Map(this.groups[type].map((group) => [group.name, 0]));
    const count = (/** @type {string|undefined} */ name) => { if (name != null) out.set(name, (out.get(name) || 0) + 1); };
    // An item is counted once in a group, in however many of its
    // categories it is filed: a playlist's channel of three tags is in two
    // categories of each (js/m3usource.js).
    for (const it of items) {
      if (it.cats.length === 1) count(groupOf.get(it.cats[0]));
      else for (const name of new Set(it.cats.map((id) => groupOf.get(id)))) count(name);
    }
    return out;
  }

  /* ----------------------------------------------------------------- lists */

  /** @param {CatalogueType} type */
  isFull(type) { return this.full[type] != null; }

  /**
   * One category's contents. Uses the whole list when it is already in memory.
   * @param {CatalogueType} type
   * @param {string} categoryId
   * @param {RequestOptions} [options]
   * @returns {Promise<CatalogueItem[]>}
   */
  async categoryItems(type, categoryId, { signal } = {}) {
    if (this.full[type]) return this.full[type].filter((it) => it.cats.includes(categoryId));
    const key = `${type}:${categoryId}`;
    const hit = this.byCategory.get(key);
    if (hit) return hit;
    return this.share(key, async () => {
      const at = Date.now();
      const items = sortItems(this.withLogos(type, await this.api.streams(type, categoryId, { signal })));
      this.keepList(key, items, at);
      return items;
    });
  }

  /**
   * A category's or a group's list, kept in memory with the time it was asked for.
   * @param {string} key
   * @param {CatalogueItem[]} items
   * @param {number} at
   */
  keepList(key, items, at) {
    this.byCategory.set(key, items);
    if (this.listsAt == null || at < this.listsAt) this.listsAt = at;
  }

  /**
   * A type's whole list. Returns at once if already loaded or cached.
   * @param {CatalogueType} type
   * @param {StreamOptions & { force?: boolean }} [options]
   * @returns {Promise<CatalogueItem[]>}
   */
  async ensureFull(type, { onProgress, force = false, signal } = {}) {
    if (this.full[type] && !force) return this.full[type];
    return this.share(`full:${type}`, async () => {
      const key = `${this.scope}full:${type}`;
      if (!force) {
        const cached = await cacheEntry(key, TTL.full);
        if (cached) { this.setFull(type, cached.value, cached.at); return this.full[type]; }
      }
      const items = await this.api.streams(type, null, { onProgress, signal });
      this.setFull(type, items, Date.now());
      if (!this.api.partial?.(type)) await cachePut(key, items);
      return this.full[type];
    });
  }

  /**
   * @param {CatalogueType} type
   * @param {CatalogueItem[]} items
   * @param {number} [at]
   */
  setFull(type, items, at) {
    this.full[type] = sortItems(this.withLogos(type, items));
    this.fullAt[type] = at || Date.now();
    // The search index once: folding 55,000 names per keystroke would be
    // visible stutter.
    this.keys[type] = this.full[type].map((it) => searchKey(it.n));
    this.byCategory.clear();
    this.listsAt = null;
    if (type === 'live') this.globalIds = null;
  }

  /**
   * Everything the viewer can see the catalogue through, fetched again: the
   * categories, the whole lists already loaded, and — the part Refresh
   * used to miss — the categories and groups opened this session, which
   * stayed in memory as they were first fetched. They are dropped rather
   * than fetched here: the caller asks again for the one on screen, and the
   * rest are fetched when they are next opened.
   *
   * The series' episode lists go too, from memory and from the cache: a
   * series still running is where new things appear. A film's details are
   * kept; they are a title's facts and do not change.
   * @param {StreamOptions} [options]
   */
  async refresh({ signal, onProgress } = {}) {
    // A playlist is one file behind every list: it is downloaded again
    // first, and the lists below are read from the new one.
    if (this.api.reload) await this.api.reload({ signal });
    await this.loadCategories({ force: true, signal });
    for (const type of TYPES) {
      if (this.full[type]) await this.ensureFull(type, { force: true, onProgress, signal });
    }
    this.byCategory.clear();
    this.listsAt = null;
    for (const key of [...this.details.keys()]) if (key.startsWith('series:')) this.details.delete(key);
    await cacheClear(`${this.scope}series:`);
  }

  /**
   * Whether anything in memory is older than the cache would have let it
   * be: a tab left open for a day still shows the day-old lists, because
   * nothing in memory is asked about again by itself.
   * @param {number} [now]
   * @returns {boolean}
   */
  isStale(now = Date.now()) {
    if (this.categoriesAt != null && now - this.categoriesAt > TTL.categories) return true;
    if (this.listsAt != null && now - this.listsAt > TTL.full) return true;
    return TYPES.some((type) => this.fullAt[type] != null && now - this.fullAt[type] > TTL.full);
  }

  /**
   * The ids of the live channels that are in many countries' lists, out of
   * the whole list (js/international.js); null until it is loaded. Worked
   * out once per list: 31,000 channels take some 40 ms.
   * @returns {Set<string>|null}
   */
  international() {
    if (!this.full.live) return null;
    if (!this.globalIds) this.globalIds = internationalChannels(this.full.live, this.groups.live);
    return this.globalIds;
  }

  /**
   * Searches the whole list; requires ensureFull().
   *
   * Matches are ordered by relevance: a plain substring search would put
   * "KYLE COLLECTION" and "Pink Style" ahead of the Yle channels for the
   * query "yle". A match at the start of a word therefore always beats one
   * found mid-word. Equally ranked matches keep the whole list's order,
   * which is alphabetical.
   * @param {CatalogueType} type
   * @param {string} query
   * @param {string|null} [categoryId]
   * @returns {CatalogueItem[]}
   */
  search(type, query, categoryId) {
    const items = this.full[type];
    if (!items) return [];
    const keys = this.keys[type];
    const terms = searchTerms(query);
    // The words back together, for the test that comes first: a name that
    // reads the way the query was typed is the better answer.
    const phrase = terms.join(' ');
    /** @type {[number, number][]} */
    const scored = [];
    for (let i = 0; i < items.length; i++) {
      if (categoryId && !items[i].cats.includes(categoryId)) continue;
      if (!terms.length) { scored.push([0, i]); continue; }
      const score = queryScore(keys[i], terms, phrase);
      if (score == null) continue;
      scored.push([score, i]);
    }
    scored.sort((a, b) => a[0] - b[0] || a[1] - b[1]);
    return scored.map(([, i]) => items[i]);
  }

  /**
   * Per-category counts — known only once the whole list has been fetched.
   * @param {CatalogueType} type
   * @returns {Map<string, number>|null}
   */
  categoryCounts(type) {
    const items = this.full[type];
    if (!items) return null;
    const counts = new Map();
    for (const it of items) for (const c of it.cats) counts.set(c, (counts.get(c) || 0) + 1);
    return counts;
  }

  /* --------------------------------------------------------------- details */

  // v2 retains external title IDs and trailers missing from earlier cache entries.
  /**
   * @param {string} seriesId
   * @returns {Promise<any>} the series' details and episodes, see seriesInfo() in js/api.js
   */
  async seriesEpisodes(seriesId) {
    const key = `series:v3:${seriesId}`;
    if (this.details.has(key)) return this.details.get(key);
    return this.share(key, async () => {
      let info = await cacheGet(this.scope + key, TTL.seriesInfo);
      if (!info) {
        info = await this.api.seriesInfo(seriesId, { item: await this.seriesItem(seriesId) });
        await cachePut(this.scope + key, info);
      }
      this.details.set(key, info);
      return info;
    });
  }

  /**
   * The series' row in the lists, for a source that reads its episodes from it (a portal whose shows are
   * film rows). The whole list is asked for only when such a source has no list holding the row.
   * @param {string} seriesId
   */
  async seriesItem(seriesId) {
    const find = (list) => list?.find((it) => String(it.id) === String(seriesId));
    let item = find(this.full.series);
    for (const [key, list] of this.byCategory) if (!item && key.startsWith('series:')) item = find(list);
    if (item || !(await this.api.showsInFilms?.())) return item;
    return find(await this.ensureFull('series'));
  }

  /**
   * @param {string} vodId
   * @returns {Promise<any>} the film's details, see vodInfo() in js/api.js
   */
  async movieDetails(vodId) {
    // v3 keeps the TMDb id a panel names (externalMetadata in js/titlelinks.js).
    const key = `vod:v3:${vodId}`;
    if (this.details.has(key)) return this.details.get(key);
    return this.share(key, async () => {
      let info = await cacheGet(this.scope + key, TTL.vodInfo);
      if (!info) { info = await this.api.vodInfo(vodId); await cachePut(this.scope + key, info); }
      // What the player measured is the film's length, whatever the
      // provider says of it.
      const measured = Number(await cacheGet(this.scope + `length:${vodId}`));
      if (measured > 0) info.durationSec = measured;
      this.details.set(key, info);
      return info;
    });
  }

  /**
   * A film's length as the player found it, kept in place of the
   * provider's: one provider said "10 min" of a film of 1 h 33 min, in
   * both of its fields, and no reading of them could mend that. Kept on a
   * key of its own that does not expire, as the details it corrects are
   * fetched again every 90 days.
   * @param {string} vodId
   * @param {number} seconds
   */
  async noteLength(vodId, seconds) {
    const info = this.details.get(`vod:v3:${vodId}`);
    if (info) info.durationSec = seconds;
    await cachePut(this.scope + `length:${vodId}`, seconds);
  }

  /**
   * Only the current viewport needs durations; scrolling replaces the queue.
   * @param {CatalogueItem[]} items
   * @param {(id: string, info: any) => void} onUpdate
   * @param {{ fetch?: boolean }} [options] fetch: false puts on the rows only
   *        what the cache holds and asks the provider nothing
   */
  warmMovieDurations(items, onUpdate, { fetch = true } = {}) {
    for (const item of items) {
      if (item.k !== 1 || item.details) continue;
      const cached = this.details.get(`vod:v3:${item.id}`);
      if (cached) {
        item.details = cached;
        item.durationSec = cached.durationSec;
        onUpdate(item.id, cached);
      }
    }
    const wanted = items.filter(item => item.k === 1 && !item.durationSec && !item.details && !this.movieAttempts.has(item.id));
    if (!fetch) {
      this.movieQueue = [];
      for (const item of wanted) {
        const key = `vod:v3:${item.id}`;
        if (this.movieLooked.has(key)) continue;
        this.movieLooked.add(key);
        cacheGet(this.scope + key, TTL.vodInfo).then((info) => {
          if (!info) return;
          this.details.set(key, info);
          item.details = info;
          item.durationSec = info.durationSec;
          onUpdate(item.id, info);
        });
      }
      return;
    }
    this.movieQueue = wanted.map(item => ({ item, onUpdate }));
    this.drainMovieDurations();
  }

  drainMovieDurations() {
    while (this.movieWorkers < 2 && this.movieQueue.length) {
      const { item, onUpdate } = this.movieQueue.shift();
      if (this.movieAttempts.has(item.id)) continue;
      this.movieAttempts.add(item.id);
      this.movieWorkers++;
      this.movieDetails(item.id).then(info => {
        item.details = info;
        item.durationSec = info.durationSec;
        onUpdate(item.id, info);
      }).catch(() => {
        // Optional metadata: leave the duration blank, and do not retry on every paint.
      }).finally(() => {
        this.movieWorkers--;
        this.drainMovieDurations();
        // Idle only when the last request just ended: said on every drain,
        // an idle queue asked the list to refilter, the refilter's paint
        // asked the queue, and a cut list was drawn every 400 ms.
        if (!this.movieWorkers && !this.movieQueue.length) this.onMoviesIdle?.();
      });
    }
  }

  /* ------------------------------------------------------------------ misc */

  /**
   * The channels' logos, from tv-logos rather than from the provider
   * (js/logos.js). Applied wherever channels enter the library, cached
   * lists included: the index ships with the app and a release may know
   * logos the list in IndexedDB was built without.
   *
   * A channel with no match keeps the address the provider sent.
   * @param {CatalogueType} type
   * @param {CatalogueItem[]} items
   * @returns {CatalogueItem[]} the same array
   */
  withLogos(type, items) {
    if (type !== 'live') return items;
    for (const item of items) {
      const logo = channelLogo(item.n, this.channelCodes(item));
      if (logo) item.logo = logo;
    }
    return items;
  }

  /**
   * The country codes a channel's categories name.
   * @param {CatalogueItem} item
   * @returns {string[]}
   */
  channelCodes(item) {
    const cats = item.cats || [];
    // Nearly every channel is in one category, and that category's codes
    // have been worked out already: there is nothing to merge.
    if (cats.length === 1) return this.catCodes.get(cats[0]) || [];
    /** @type {string[]} */
    const out = [];
    for (const id of cats) {
      for (const code of this.catCodes.get(id) || []) if (!out.includes(code)) out.push(code);
    }
    return out;
  }

  /**
   * Prevents the same fetch from running twice concurrently.
   * @template T
   * @param {string} key
   * @param {() => Promise<T>} factory
   * @returns {Promise<T>}
   */
  share(key, factory) {
    const running = this.pending.get(key);
    if (running) return running;
    const promise = factory().finally(() => this.pending.delete(key));
    this.pending.set(key, promise);
    return promise;
  }

  async reset() {
    this.categories = { live: [], movie: [], series: [] };
    this.groups = { live: [], movie: [], series: [] };
    /** @type {Partial<PerType<Map<string, string>>>} */
    this.labels = {};
    /** @type {string|null} */
    this.labelTag = null;
    this.full = { live: null, movie: null, series: null };
    this.keys = { live: null, movie: null, series: null };
    this.fullAt = { live: null, movie: null, series: null };
    this.categoriesAt = null;
    this.listsAt = null;
    this.catCodes.clear();
    this.globalIds = null;
    this.byCategory.clear();
    this.details.clear();
    this.movieQueue = [];
    this.movieAttempts.clear();
    await cacheClear();
  }
}

// 0 = the name starts with the query, 1 = a word starts with it, 2 = found
// mid-word. Channel names often carry a country code up front ("FI: Yle
// TV1"), so a start right after such a tag also counts as a word start.
/**
 * How well a name answers the query, lower is better, null for no answer.
 *
 * A name carrying the words together and in the order they were typed is
 * scored by where they sit — the start of the name, the start of a word,
 * mid-word. A name carrying them all but scattered, "News CNN" for "cnn
 * news", answers too and scores below every contiguous one, so a viewer who
 * did type the name in order still sees it first.
 * @param {string} name the name's search key
 * @param {string[]} terms
 * @param {string} phrase
 * @returns {number|null}
 */
function queryScore(name, terms, phrase) {
  const at = name.indexOf(phrase);
  if (at !== -1) return matchScore(name, phrase, at);
  if (terms.length < 2) return null;
  let worst = 0;
  for (const term of terms) {
    const found = name.indexOf(term);
    if (found === -1) return null;
    worst = Math.max(worst, matchScore(name, term, found));
  }
  // Above every contiguous score, whatever the words did inside the name.
  return 3 + worst;
}

/**
 * @param {string} name
 * @param {string} query
 * @param {number} at
 * @returns {number}
 */
function matchScore(name, query, at) {
  if (at === 0) return 0;
  const before = name.charCodeAt(at - 1);
  const isBoundary = before === 32 || before === 58 || before === 45 || before === 40 || before === 46;
  return isBoundary ? 1 : 2;
}

/**
 * The provider's category names hold two levels encoded into one string:
 * "Sweden - Sport", "Movies: NL - Kids". They are split into a
 * country/subject and a topic, so that 519 categories fit into 81 rows.
 *
 * How the two are joined is the provider's own habit, and it is read from
 * the list as a whole, one list at a time, as a provider may write its
 * channels one way and its films another:
 * - a spaced dash ("Sweden - Sport") is split wherever it stands;
 * - a code closed by a bar ("UK| Sport", "|SE| Barn") is split when most
 *   of the list is written so. A lone "MTV | HD" in a list of another
 *   habit is a name, as it always was;
 * - with neither, the first word is the subject ("France Series", "France
 *   Netflix"), but only in a list still too long to read and only for a
 *   word several categories begin with (byFirstWord). A list of a few
 *   dozen stays as its provider wrote it: "Nordic 4K" and "Nordic Kids"
 *   are two rows a viewer may have starred by those names. In such a
 *   list the names written in Arabic are one group, "Arabic".
 * @param {Category[]} categories
 * @returns {Group[]}
 */
export function buildGroups(categories) {
  const prefix = commonPrefix(categories.map((c) => c.name));
  const barred = categories.filter((c) => BARRED.test(c.name)).length * 2 > categories.length;
  const parts = categories.map((cat) => ({ cat, ...splitCategoryName(cat.name, prefix, barred) }));
  if (new Set(parts.map((p) => p.group)).size > READABLE_GROUPS) byFirstWord(parts);
  /** @type {Map<string, Group>} */
  const map = new Map();
  for (const { cat, group, sub } of parts) {
    let entry = map.get(group);
    if (!entry) { entry = { name: group, cats: [] }; map.set(group, entry); }
    entry.cats.push({ id: cat.id, name: cat.name, sub });
  }
  return [...map.values()].sort((a, b) => collator().compare(a.name, b.name));
}

// "UK| Sport", "|SE| Barn", "EX-YU | Sport": the code as name.js reads it
// in front of a channel's name, closed by a bar and followed by a topic.
const BARRED = /^\s*\|?\s*([\p{L}\p{N}]{2,6}(?:[-/][\p{L}\p{N}]{2,6})?)\s*\|\s*(?=\S)/u;

// More groups than this and the sidebar is a list to search, not to read:
// measured on a provider whose several hundred series categories carried no separator
// at all. The lists that were fine unsplit have a few dozen.
const READABLE_GROUPS = 100;

/**
 * The names left whole take their first word as the group when another
 * category begins with it or a group already goes by it: "France Series"
 * and "France Cinema" become France's two topics, and "PT/BR Novelas"
 * joins the group "PT/BR - Kids" made. A word nothing else shares stays in
 * its name, and so does a number ("2026 Ramadan" is not the year's group).
 * @param {{ group: string, sub: string|null }[]} parts changed in place
 */
function byFirstWord(parts) {
  // A name written in Arabic among Latin ones is the Arabic section,
  // whatever its first word ("Films", "Series", "Plays" and a hundred
  // more made a group each): one group, named as a provider that has an
  // "Arabic" group names it, and each category a topic of it in its own
  // words.
  for (const part of parts) {
    if (part.sub != null) continue;
    const letters = part.group.match(/\p{L}/gu) || [];
    const arabic = part.group.match(/\p{Script=Arabic}/gu) || [];
    if (arabic.length * 2 > letters.length) { part.sub = part.group; part.group = 'Arabic'; }
  }
  const first = (/** @type {string} */ name) => /^(\S*\p{L}\S*)\s+(\S.*)$/u.exec(name);
  const counts = new Map();
  const count = (/** @type {string} */ word) => counts.set(word, (counts.get(word) || 0) + 1);
  for (const part of parts) {
    if (part.sub != null) count(part.group);
    else count(first(part.group)?.[1] ?? part.group);
  }
  for (const part of parts) {
    const m = part.sub == null ? first(part.group) : null;
    if (m && counts.get(m[1]) > 1) { part.group = m[1]; part.sub = m[2]; }
  }
}

/**
 * A "Movies:"-style prefix shared by all of them is pure repetition.
 * @param {string[]} names
 * @returns {string|null}
 */
function commonPrefix(names) {
  if (names.length < 4) return null;
  const counts = new Map();
  for (const name of names) {
    const m = /^([^:]{1,20}):\s+/.exec(name);
    if (m) counts.set(m[1], (counts.get(m[1]) || 0) + 1);
  }
  for (const [prefix, count] of counts) {
    if (count >= names.length * 0.8) return `${prefix}: `;
  }
  return null;
}

/**
 * @param {string} name
 * @param {string|null} [prefix]
 * @param {boolean} [barred] the list writes "UK| Sport" (buildGroups)
 * @returns {{ group: string, sub: string|null }}
 */
export function splitCategoryName(name, prefix, barred = false) {
  let rest = prefix && name.startsWith(prefix) ? name.slice(prefix.length) : name;
  rest = rest.trim();
  const bar = barred ? BARRED.exec(rest) : null;
  if (bar) return { group: bar[1], sub: rest.slice(bar[0].length).trim() };
  const i = rest.indexOf(' - ');
  if (i === -1) return { group: rest, sub: null };
  return { group: rest.slice(0, i).trim(), sub: rest.slice(i + 3).trim() };
}
