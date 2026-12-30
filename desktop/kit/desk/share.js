// @ts-check
// Favourites and history between Kit and the app. Both directions go through here: the app's
// records read as the web player's items, and Kit's changes told to the app.

const parsed = (key) => { try { return JSON.parse(localStorage.getItem(key) || '{}') || {}; } catch { return {}; } };
const time = (value) => (typeof value === 'number' ? value : Date.parse(value || '') || 0);

/** Channels and films of a playlist by their address, with the web player's ids for them. */
function m3uItems(row, wanted, { classify, shortHash }) {
  const found = new Map();
  if (!wanted.size) return found;
  for (const channel of row.playlist?.items || []) {
    if (!wanted.has(channel.url) || found.has(channel.url)) continue;
    const name = String(channel.name || '');
    const group = String(channel.group?.title || '');
    const attrs = { 'tvg-id': channel.tvg?.id || '' };
    const type = classify({ attrs, name, url: channel.url });
    if (type === 'series') continue;
    found.set(channel.url, {
      id: shortHash(type === 'live' ? `l|${attrs['tvg-id']}|${name}|${group}` : `m|${name}|${group}`),
      k: type === 'live' ? 0 : 1, n: name, logo: channel.tvg?.logo || '', cats: [], direct: channel.url,
      ...(type === 'live' ? { epgId: channel.tvg?.id || channel.tvg?.name || name, num: 0 } : { ext: 'mp4' }),
    });
  }
  return found;
}

const STALKER_KIND = { itv: 0, vod: 1 };
function stalkerItem(entry) {
  const k = STALKER_KIND[entry?.category_id];
  if (k === undefined) return null;
  const id = String(entry.id ?? entry.stream_id ?? '');
  if (!id) return null;
  return { id, k, n: String(entry.name || entry.o_name || entry.title || ''), logo: String(entry.logo || entry.cover || ''), cats: [], cmd: String(entry.cmd || ''), num: Number(entry.number) || 0, epgId: id };
}

/** "live:12", "movie:3", or a plain number of an old record (a channel). */
function xtreamRef(value) {
  const match = /^(?:(live|movie):)?(\d+)$/.exec(String(value));
  return match ? { k: match[1] === 'movie' ? 1 : 0, id: match[2] } : null;
}

function xtreamNamed(row, ref) {
  const snapshot = [].concat(parsed('xtream-collection-items')[row._id] || [])
    .find((item) => String(item.xtream_id) === ref.id && (item.type === 'movie' ? 1 : 0) === ref.k);
  return {
    id: ref.id, k: ref.k, n: String(snapshot?.title || snapshot?.name || ''), logo: String(snapshot?.poster_url || snapshot?.stream_icon || ''), cats: [],
    ...(ref.k === 0 ? { epgId: '', num: 0 } : { ext: snapshot?.container_extension || 'mp4' }),
  };
}

export function favoriteItems(row, account, tools) {
  if (account.type === 'xtream') {
    return [].concat(parsed('xtream-favorites')[row._id] || []).map(xtreamRef).filter(Boolean).map((ref) => xtreamNamed(row, ref));
  }
  const list = row.favorites || [];
  if (account.type === 'stalker') return list.map(stalkerItem).filter(Boolean);
  const urls = new Set(list.filter((entry) => typeof entry === 'string'));
  const items = m3uItems(row, urls, tools);
  return [...urls].map((url) => items.get(url)).filter(Boolean);
}

export function recentItems(row, account, tools) {
  if (account.type === 'xtream') {
    return [].concat(parsed('xtream-recent-items')[row._id] || []).slice(0, 100).map((entry) => {
      const ref = xtreamRef(entry.collectionItem?.type === 'movie' ? `movie:${entry.id}` : entry.id);
      return ref && { ...xtreamNamed(row, ref), watchedAt: time(entry.viewedAt) };
    }).filter(Boolean);
  }
  const list = [].concat(row.recentlyViewed || []).slice(0, 100);
  if (account.type === 'stalker') {
    return list.map((entry) => { const item = stalkerItem(entry); return item && { ...item, watchedAt: time(entry.added_at) }; }).filter(Boolean);
  }
  const items = m3uItems(row, new Set(list.map((entry) => entry.url)), tools);
  return list.map((entry) => { const item = items.get(entry.url); return item && { ...item, watchedAt: time(entry.added_at) }; }).filter(Boolean);
}

/* ------------------------------------------------------- Kit → app */

const keyOf = (item) => `${item.k}:${item.id}`;
const shared = (item) => item && (item.k === 0 || item.k === 1);

export function watchShare() {
  const kit = /** @type {any} */ (window).__yaiKit;
  window.chrome.storage.onChanged.addListener(async (changes) => {
    for (const [name, change] of Object.entries(changes)) {
      const match = /^(favorites|recents):(.*)$/.exec(name);
      if (!match) continue;
      const before = new Map([].concat(change.oldValue || []).filter(shared).map((item) => [keyOf(item), item]));
      const after = new Map([].concat(change.newValue || []).filter(shared).map((item) => [keyOf(item), item]));
      const added = [...after.values()].filter((item) => {
        const had = before.get(keyOf(item));
        return !had || (match[1] === 'recents' && had.watchedAt !== item.watchedAt);
      });
      // History only loses an entry here when the viewer removes it: the cut at 100 is not that.
      const removed = [...before.values()].filter((item) => !after.has(keyOf(item)) && (match[1] === 'favorites' || after.size < 100));
      if (!added.length && !removed.length) continue;
      const { accountKey } = await import('../js/config.js');
      const accounts = (await kit.storage.get('accounts')).accounts || [];
      const account = accounts.find((one) => accountKey(one) === match[2]);
      if (account?.id?.startsWith('desk-')) kit.say('share', account.id.slice('desk-'.length), match[1], added, removed);
    }
  });
}
