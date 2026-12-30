// @ts-check
// Only construct links to known public services; never navigate to a
// provider-supplied URL or guess a title ID from the provider's own item ID.
function webUrl(value) {
  try {
    const url = new URL(String(value));
    return /^https?:$/.test(url.protocol) && !url.username && !url.password ? url : null;
  } catch { return null; }
}

export function imdbId(value) {
  const text = String(value ?? '').trim();
  if (/^tt\d{7,12}$/.test(text)) return text;
  const url = webUrl(text);
  return url && /^(www\.|m\.)?imdb\.com$/.test(url.hostname)
    ? url.pathname.match(/^\/title\/(tt\d{7,12})(?:\/|$)/)?.[1] || '' : '';
}

export function trailerUrl(value) {
  const text = String(value ?? '').trim();
  let id = /^[\w-]{11}$/.test(text) ? text : '';
  const url = webUrl(text);
  if (url?.hostname === 'youtu.be') id = url.pathname.slice(1).split('/')[0];
  if (url && /^(www\.|m\.)?youtube\.com$/.test(url.hostname)) {
    id = url.pathname === '/watch' ? url.searchParams.get('v') : url.pathname.match(/^\/(?:embed|shorts)\/([\w-]+)/)?.[1];
  }
  return /^[\w-]{11}$/.test(id || '') ? `https://www.youtube.com/watch?v=${id}` : '';
}

/** A person's name searched on IMDb: the only place a name is sent, and only when clicked. */
export function personUrl(name) {
  const text = String(name ?? '').trim();
  return text ? `https://www.imdb.com/find/?${new URLSearchParams({ q: text, s: 'nm' })}` : '';
}

/** Preserve identifiers before the API response is reduced and cached. */
export function externalMetadata(info, fallback = {}) {
  const first = (values, parse) => values.map(parse).find(Boolean) || '';
  return {
    title: [info.name, info.title, fallback.name].find(v => typeof v === 'string' && v.trim())?.trim() || '',
    imdbId: first([info.imdb_id, info.imdb, info.imdb_url, info.external_ids?.imdb_id, fallback.imdb_id], imdbId),
    trailer: first([info.youtube_trailer, info.trailer, fallback.youtube_trailer], trailerUrl),
    // Many panels pass on the id they matched the title to on TMDb.
    tmdbId: first([info.tmdb_id, info.tmdb, fallback.tmdb_id], tmdbId),
  };
}

/** A TMDb id as a panel gives it: a number, or a themoviedb.org address. */
export function tmdbId(value) {
  const text = String(value ?? '').trim();
  if (/^\d{1,9}$/.test(text) && Number(text) > 0) return text;
  const url = webUrl(text);
  return url && /^(www\.)?themoviedb\.org$/.test(url.hostname) ? url.pathname.match(/^\/(?:movie|tv)\/(\d{1,9})(?:[-/]|$)/)?.[1] || '' : '';
}

export function titleLinks(item, info = {}) {
  info ||= {};
  const name = String(info.title || item.n || '').trim();
  const year = String(info.releaseDate || item.year || '').match(/\b(?:19|20)\d{2}\b/)?.[0] || '';
  const query = [name, year && !name.includes(year) ? year : ''].filter(Boolean).join(' ');
  const imdb = imdbId(info.imdbId);
  const trailer = trailerUrl(info.trailer);
  const links = [];
  if (imdb || query) links.push({ service: 'imdb', search: !imdb, href: imdb
    ? `https://www.imdb.com/title/${imdb}/` : `https://www.imdb.com/find/?${new URLSearchParams({ q: query, s: 'tt' })}` });
  // The film's or the series' page on TMDb, only where the panel named its
  // id: a search there would be a guess, as IMDb's search already is.
  const tmdb = (item.k === 1 || item.k === 2) && tmdbId(info.tmdbId);
  if (tmdb) links.push({ service: 'tmdb', href: `https://www.themoviedb.org/${item.k === 1 ? 'movie' : 'tv'}/${tmdb}` });
  if (trailer) links.push({ service: 'trailer', href: trailer });
  return links;
}
