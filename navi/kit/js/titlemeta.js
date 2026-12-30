// @ts-check
// What a film's or a series' name and the list around it say beyond the
// name itself: the year a title repeats, which of two copies of one film is
// which, the other parts of the same series of films, and what the provider
// added lately. Pure functions over catalogue items, for the covers
// (js/rows.js, js/coversui.js), the player's title (js/playing.js) and the
// details strip (js/infostrip.js); dev/unitcheck.mjs tests them.

import { searchKey, unfiled } from './name.js';

// A year at the end of a name, as providers write it: "Lakana - 2022",
// "Iron Tide (2009)", "Planet Arctic 2019".
const TRAILING_YEAR = /\s*(?:[-–—:|]\s*|\(\s*|\[\s*)?((?:19|20)\d{2})\s*[)\]]?\s*$/;

/**
 * The name without the year at its end, when that is the item's own year:
 * the year has a place of its own beside it, and a title shown twice as
 * long as it needs to be loses its end to an ellipsis first.
 */
export function titleWithoutYear(name, year) {
  const text = String(name ?? '');
  const match = text.match(TRAILING_YEAR);
  if (!match || (year && Number(match[1]) !== Number(year))) return text;
  const rest = text.slice(0, match.index).trim();
  return rest || text;
}

/**
 * Whether a name says its year already ("Iron Tide (2009)", "2009: Lost
 * Memories"): the facts beside it then leave the year out, rather than
 * reading "Iron Tide (2009)" and "2009" again. A year inside a longer
 * number is not one.
 */
export function nameHasYear(name, year) {
  const value = Number(year);
  if (!Number.isInteger(value) || value < 1000) return false;
  return new RegExp(`(?:^|\\D)${value}(?:\\D|$)`).test(String(name ?? ''));
}

// Words in a name that say which copy of a film this is.
const QUALITY = /\b(4k|uhd|2160p|fhd|1080p|hd|720p|sd|hdr10\+?|hdr|dolby ?vision|dv|3d|imax|multi[- ]?sub(?:s)?|multi[- ]?audio|dubbed|sub(?:bed)?)\b/gi;

/**
 * What a name says about the copy: its bracketed tags and its quality
 * words, as written ("4K", "Multi-Sub"), without the year.
 */
export function nameTags(name) {
  const text = String(name ?? '');
  const tags = [];
  for (const [, inner] of text.matchAll(/[[(]([^\])]+)[\])]/g)) {
    const tag = inner.trim();
    if (tag && !/^(?:19|20)\d{2}$/.test(tag)) tags.push(tag);
  }
  const outside = text.replace(/[[(][^\])]*[\])]/g, ' ');
  for (const [word] of outside.matchAll(QUALITY)) tags.push(word.toUpperCase().replace(/\s+/g, ' '));
  const seen = new Set();
  return tags.filter((tag) => {
    const key = tag.toLowerCase().replace(/[^a-z0-9]/g, '');
    if (seen.has(key)) return false;
    seen.add(key);
    return true;
  });
}

/** The title alone, for telling copies of one film apart from different films. */
export function titleKey(item) {
  // Without the tag the list filed it by: "Q+ - Tide" and "4K-Q+ - Tide"
  // were two films to this, and a group showed every title it has in 4K twice.
  const bare = titleWithoutYear(unfiled(item.n).replace(/[[(][^\])]*[\])]/g, ' ').replace(QUALITY, ' '), item.year);
  return `${item.k}|${searchKey(bare).replace(/\s+/g, ' ').trim()}|${item.year || ''}`;
}

/**
 * One copy of each title, in the first copy's place: a provider files the
 * same film under each language it has (Movies: Spanish, Movies: Arabic…)
 * and sometimes twice under one, and a list of 57,000 showed it six times
 * over, told apart by "Version 1, 2, 3". The copy shown is the first, or
 * the one `prefer` picks (the starred one: a favourite copy kept out of the
 * list would leave the card unstarred and "Show only favourites" without
 * it). The others are the film's own page's business (relatedTitles).
 * @template T
 * @param {T[]} items
 * @param {(item: T) => boolean} [prefer]
 * @returns {T[]}
 */
export function oneCopyEach(items, prefer = () => false) {
  const chosen = new Map();
  for (const item of items) {
    const it = /** @type {any} */ (item);
    if (it.k !== 1 && it.k !== 2) continue;
    const key = titleKey(it);
    const had = chosen.get(key);
    if (!had || (!prefer(had) && prefer(item))) chosen.set(key, item);
  }
  const placed = new Set();
  const out = [];
  for (const item of items) {
    const it = /** @type {any} */ (item);
    if (it.k !== 1 && it.k !== 2) { out.push(item); continue; }
    const key = titleKey(it);
    if (placed.has(key)) continue;
    placed.add(key);
    out.push(chosen.get(key));
  }
  return out;
}

/**
 * Which copy each one is, for the titles a list holds more than once:
 * a map from `${k}:${id}` to the labels that tell it from the others —
 * where it is filed (placeOf: "Spanish", "Thriller"), the name's tags and
 * the file's format, those of them that differ. A copy that nothing tells
 * apart has none.
 * @param {any[]} items
 * @param {(item: any) => string} [placeOf]
 */
export function versionLabels(items, placeOf = () => '') {
  const groups = new Map();
  for (const item of items) {
    if (item.k !== 1 && item.k !== 2) continue;
    const key = titleKey(item);
    if (!groups.has(key)) groups.set(key, []);
    groups.get(key).push(item);
  }
  const labels = new Map();
  for (const copies of groups.values()) {
    if (copies.length < 2) continue;
    const features = copies.map((item) => [placeOf(item), ...nameTags(item.n), ...(item.k === 1 && item.ext ? [String(item.ext).toUpperCase()] : [])].filter(Boolean));
    // A feature every copy shares tells none of them apart.
    const count = new Map();
    for (const list of features) for (const f of new Set(list)) count.set(f, (count.get(f) || 0) + 1);
    copies.forEach((item, i) => {
      const own = features[i].filter((f) => count.get(f) < copies.length);
      if (own.length) labels.set(`${item.k}:${item.id}`, own);
    });
  }
  return labels;
}

/**
 * The part of a title that a series of films shares: "Luottomies-elokuva:
 * All in" and "Luottomies-elokuva: Lepoloma" are both "luottomies
 * elokuva"; "Iron Tide 2" is "iron tide". Null for a title with no such
 * part, which then belongs to no series.
 */
export function franchiseKey(name, year) {
  let text = titleWithoutYear(String(name ?? '').replace(/[[(][^\])]*[\])]/g, ' ').replace(QUALITY, ' '), year).trim();
  const cut = text.search(/\s*[:–—]\s+|\s+-\s+/);
  if (cut > 0) text = text.slice(0, cut);
  else {
    // A sequel's number: "Iron Tide 2", "Iron Tide II". A first part has none.
    const numbered = text.match(/^(.*\S)\s+(?:\d{1,2}|ii|iii|iv|v|vi)$/i);
    if (numbered) text = numbered[1];
  }
  const key = searchKey(text).replace(/\s+/g, ' ').trim();
  // A word or two of four letters is too common to make a series ("The",
  // "Love"): such titles are left alone.
  return key.replace(/\s/g, '').length >= 5 ? key : null;
}

// A picture's size as a list writes it, to the mark a cover carries.
const BOUND = (words) => new RegExp(`(?<![a-z0-9])(?:${words})(?![a-z0-9])`, 'i');
/** @type {[string, RegExp][]} */
const SIZE_MARKS = [['8K', BOUND('8k|4320p|8192p')], ['4K', BOUND('4k|uhd|2160p|3840p')], ['FHD', BOUND('fhd|1080p')], ['HD', BOUND('hd|720p')], ['SD', BOUND('sd|576p|480p')]];

/**
 * Which copy of a title this is, in two or three letters for the corner
 * of its cover: "8K", "4K", "FHD", "HD", "SD", or '' when nothing says.
 * Read from the title's own name first ("4K-Q+ - Tide", "Tide 2160p"),
 * though not its "HD" or "SD", which may be words of a title; then from
 * the picture the file was found to hold; then from its category ("Movies
 * ⁴ᴷ ³⁸⁴⁰ᴾ", "Filmy 4K"). Since one card stands for every copy of a title,
 * the name alone no longer tells them apart.
 * @param {string|null|undefined} name the provider's name
 * @param {{ width?: number, height?: number }|null|undefined} video what a header read found
 * @param {string|null|undefined} category the category's name as the provider wrote it
 * @returns {string}
 */
export function qualityMark(name, video, category) {
  const title = String(name ?? '');
  for (const [mark, words] of SIZE_MARKS.slice(0, 3)) if (words.test(title)) return mark;
  if (video?.height) {
    const { width = 0, height } = video;
    return width >= 7000 || height >= 4000 ? '8K' : width >= 3200 || height >= 2000 ? '4K' : width >= 1800 || height >= 1000 ? 'FHD' : width >= 1200 || height >= 700 ? 'HD' : 'SD';
  }
  // NFKC: the letters a provider raises ("⁴ᴷ") read as the letters they are.
  const filed = String(category ?? '').normalize('NFKC');
  for (const [mark, words] of SIZE_MARKS) if (words.test(filed)) return mark;
  return '';
}

/**
 * The copies worth offering beside the one on show: each that something
 * tells apart, and, when it is the shown one that carries the mark ("4K"),
 * the first of those that carry none: that one is the copy without it.
 * Two copies nothing tells apart, the shown one included, are no choice.
 * The plain copy was once left out with them, and a film listed once for
 * its two picture sizes offered only the size the list happened to show.
 * @param {any} item the copy on show
 * @param {any[]} versions its other copies (relatedTitles)
 * @param {Map<string, string[]>} labels versionLabels of them all
 * @returns {any[]}
 */
export function versionChoices(item, versions, labels) {
  const told = (it) => labels.has(`${it.k}:${it.id}`);
  let plain = !told(item);
  return versions.filter((other) => {
    if (told(other)) return true;
    if (plain) return false;
    plain = true;
    return true;
  });
}

/**
 * The other copies of this title, the other parts of its series and the
 * titles most like it, from the items at hand (the list on screen, or the
 * whole catalogue when it is loaded), without the item itself: copies and
 * parts in order of year and then name, the alike best first. Parts and
 * alike are at most `limit` each.
 */
export function relatedTitles(item, items, { limit = 12 } = {}) {
  const own = titleKey(item);
  const series = franchiseKey(item.n, item.year);
  const versions = [];
  const parts = [];
  const seenParts = new Set();
  // Alike: filed in one of the same categories, of a genre in common, or
  // out within five years of it; two of the three, a shared category
  // counting as two. Scored rather than filtered, the best first.
  const cats = new Set(item.cats || []);
  const genres = genreSet(item.genre);
  const year = Number(item.year) || 0;
  /** @type {Map<string, { other: any, score: number }>} */
  const alike = new Map();
  for (const other of items) {
    if (other === item || other.k !== item.k || String(other.id) === String(item.id)) continue;
    const key = titleKey(other);
    if (key === own) versions.push(other);
    else if (series && franchiseKey(other.n, other.year) === series) {
      // One copy of each other part: the versions of a part are its own page's business.
      if (!seenParts.has(key)) { seenParts.add(key); parts.push(other); }
    } else {
      const score = ((other.cats || []).some((cat) => cats.has(cat)) ? 2 : 0)
        + (genres.size && other.genre && [...genreSet(other.genre)].some((g) => genres.has(g)) ? 1 : 0)
        + (year && Math.abs((Number(other.year) || 0) - year) <= 5 ? 1 : 0);
      // One copy of each title, the first met.
      if (score >= 2 && !alike.has(key)) alike.set(key, { other, score });
    }
  }
  const order = (a, b) => (Number(a.year) || 0) - (Number(b.year) || 0) || String(a.n).localeCompare(String(b.n));
  const similar = [...alike.values()]
    .sort((a, b) => b.score - a.score || (Number(b.other.rating) || 0) - (Number(a.other.rating) || 0))
    .slice(0, limit).map((entry) => entry.other);
  return { versions: versions.sort(order), parts: parts.sort(order).slice(0, limit), similar };
}

/** A provider's genre line as a set of words: "Action, Thriller" → action, thriller. */
const genreSet = (text) => new Set(String(text || '').toLowerCase().split(/\s*[,/|&]\s*/).filter(Boolean));

/** Days for which a title the provider added still counts as new. */
export const NEW_DAYS = 14;

/** Whether the provider added the item within the last NEW_DAYS. */
export function isNew(item, now = Date.now()) {
  const added = Number(item.added) || 0;
  return added > 0 && added <= now && now - added < NEW_DAYS * 86400e3;
}
