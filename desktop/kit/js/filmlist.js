// @ts-check
// Films an account of an M3U playlist gets from an address of their own:
// some providers give their channels as a playlist and their films as a
// separate list. The viewer enters the address (setup.moviesurl); nothing
// here knows a provider or works an address out.
//
// The list is an M3U playlist, whose every entry is then a film whatever its
// address looks like, or JSON. JSON has no standard for this, so it is read
// by what a film needs: an array of objects, at the top or anywhere one step
// down, each with a name and an address. The rest is taken when it is there:
//
//   { "name": "…", "url": "http…", "cover": "http…", "description": "…",
//     "year": 2024, "country": "…", "genres": ["…"] or [{ "title": "…" }],
//     "director": "…", "actors": "…", "rating": 7.1, "id": 1 }

import { spaced } from './name.js';
import { safeUrl } from './api.js';
import { extensionOf, shortHash } from './m3u.js';
import { releaseYear } from './mediafilters.js';
import { providerRating } from './rating.js';

/** The first of the keys that has something in it, as text. */
const text = (raw, ...keys) => {
  for (const key of keys) {
    const value = raw[key];
    if (typeof value === 'number' || (typeof value === 'string' && value.trim())) return String(value).trim();
  }
  return '';
};

/** Names given as an array of texts, of objects with a title, or as one text with commas. */
function names(value) {
  const list = Array.isArray(value) ? value.map((v) => (v && typeof v === 'object' ? text(v, 'title', 'name') : String(v ?? '').trim())) : String(value ?? '').split(',').map((v) => v.trim());
  return [...new Set(list.filter(Boolean))];
}

/** A film's address, whole; null when it is none a player could open. */
function filmAddress(raw, base) {
  const given = text(raw, 'url', 'stream_url', 'link');
  if (!given) return null;
  try {
    const url = new URL(given, base);
    return url.protocol === 'http:' || url.protocol === 'https:' ? url.href : null;
  } catch { return null; }
}

const filmName = (raw) => text(raw, 'name', 'title');

/**
 * The array of films in a JSON answer: the one with the most films in it, as
 * a list of genres or a page count may stand beside them.
 * @returns {Record<string, any>[]}
 */
function filmsIn(data, base) {
  const arrays = Array.isArray(data) ? [data] : data && typeof data === 'object' ? Object.values(data).filter(Array.isArray) : [];
  let best = [];
  for (const list of arrays) {
    const films = list.filter((raw) => raw && typeof raw === 'object' && filmName(raw) && filmAddress(raw, base));
    if (films.length > best.length) best = films;
  }
  return best;
}

/**
 * The films of a JSON list, in the form a playlist's have (buildCatalogue in
 * js/m3usource.js), filed under their genres. What only a film's own page
 * shows is kept apart (about, by id), so that the list held in memory stays
 * light. Null when there is not one film in it.
 * @param {any} data the parsed answer
 * @param {string} base the list's own address
 * @param {string} noGroup the category of films with no genre
 */
export function filmsFromJson(data, base, noGroup = 'Other') {
  const found = filmsIn(data, base);
  if (!found.length) return null;
  /** @type {Map<string, { id: string, name: string }>} */
  const categories = new Map();
  const items = [];
  /** @type {Record<string, any>} */
  const about = {};
  const ids = new Set();
  const category = (name) => {
    let cat = categories.get(name);
    if (!cat) { cat = { id: shortHash(`film|${name}`), name }; categories.set(name, cat); }
    return cat.id;
  };
  for (const raw of found) {
    const name = filmName(raw);
    const url = /** @type {string} */ (filmAddress(raw, base));
    const genres = names(raw.genres ?? raw.genre);
    const year = releaseYear(text(raw, 'year', 'release_date', 'releaseDate'), name);
    // By the list's own id where it has one, or by what names the film: the
    // address may carry a token that changes every day.
    const own = shortHash(`film|${text(raw, 'id') || `${name}|${year ?? ''}`}`);
    let id = own;
    for (let n = 2; ids.has(id); n++) id = `${own}~${n}`;
    ids.add(id);
    const cover = safeUrl(text(raw, 'cover', 'poster', 'logo', 'image'));
    items.push({
      id,
      k: 1,
      n: spaced(name),
      logo: cover,
      cats: (genres.length ? genres : [noGroup]).map(category),
      ext: extensionOf(url) || 'mp4',
      durationSec: 0,
      year,
      genre: genres.join(', '),
      rating: providerRating(raw),
      ratingScale: 10,
      direct: url,
      num: 0,
    });
    const originalTitle = text(raw, 'o_name', 'original_name', 'original_title');
    about[id] = {
      plot: text(raw, 'description', 'plot'),
      cast: names(raw.actors ?? raw.cast).join(', '),
      director: names(raw.director).join(', '),
      genre: genres.join(', '),
      country: names(raw.country ?? raw.countries).join(', '),
      ...(originalTitle && originalTitle !== name ? { originalTitle } : {}),
    };
  }
  return { categories: [...categories.values()], items, about };
}
