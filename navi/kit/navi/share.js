// @ts-check
// Favourites and history between the two themes. Both directions go through here:
// the classic records read as the web player's items, and Kit's changes written back.

import { classicDb, changeClassic } from './classic.js';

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

/* ------------------------------------------------------- Kit → classic */

const keyOf = (item) => `${item.k}:${item.id}`;
const shared = (item) => item && (item.k === 0 || item.k === 1);

function classicEntry(type, item, at) {
  if (type === 'stalker') {
    return { id: item.id, name: item.n, o_name: item.n, cmd: item.cmd || '', logo: item.logo || '', category_id: item.k === 0 ? 'itv' : 'vod', added_at: at };
  }
  return { source: 'm3u', id: item.direct, url: item.direct, title: item.n, channel_id: item.direct, poster_url: item.logo || '', tvg_id: item.epgId || '', tvg_name: item.n, group_title: '', category_id: 'live', added_at: new Date(at).toISOString() };
}

function writeXtream(store, playlist, added, removed, stamp) {
  const map = parsed(store);
  const name = (item) => `${item.k === 0 ? 'live' : 'movie'}:${item.id}`;
  const gone = new Set([...removed, ...added].map(name));
  const rest = [].concat(map[playlist] || []).filter((entry) => {
    const ref = xtreamRef(stamp ? entry.id : entry);
    return !ref || !gone.has(`${ref.k === 0 ? 'live' : 'movie'}:${ref.id}`);
  });
  map[playlist] = stamp
    ? [...added.map((item) => ({ id: name(item), viewedAt: new Date(item.watchedAt || Date.now()).toISOString() })), ...rest].slice(0, 100)
    : [...rest, ...added.map(name)];
  localStorage.setItem(store, JSON.stringify(map));
}

async function writeBack(account, list, added, removed) {
  // The history's newest first, as it is kept.
  if (list === 'recents') added.sort((a, b) => (b.watchedAt || 0) - (a.watchedAt || 0));
  const playlist = account.id.slice('navi-'.length);
  if (account.type === 'xtream') {
    writeXtream(list === 'favorites' ? 'xtream-favorites' : 'xtream-recent-items', playlist, added, removed, list === 'recents');
    return;
  }
  const db = await classicDb();
  if (!db) return;
  const usable = (item) => (account.type === 'stalker' ? true : Boolean(item.direct));
  await changeClassic(db, playlist, (row) => {
    const field = list === 'favorites' ? 'favorites' : 'recentlyViewed';
    const now = [].concat(row[field] || []);
    const plain = account.type === 'm3u' && list === 'favorites';
    const mark = (entry) => String(plain ? entry : account.type === 'stalker' ? entry.id : entry.url);
    const itemMark = (item) => String(account.type === 'stalker' ? item.id : item.direct);
    const gone = new Set([...removed, ...added].filter(usable).map(itemMark));
    const rest = now.filter((entry) => !gone.has(mark(entry)));
    const fresh = added.filter(usable).map((item) => (plain ? item.direct : classicEntry(account.type, item, item.watchedAt || Date.now())));
    row[field] = list === 'recents' ? [...fresh, ...rest].slice(0, 100) : [...rest, ...fresh];
  });
}

// A playlist's record is read and written whole, which for a large one takes a moment: changes are
// gathered for a few seconds (a row of channels zapped through) and written together.
const pending = new Map();
let timer = 0;
let queue = Promise.resolve();

export function flushShare() {
  clearTimeout(timer);
  const work = [...pending.values()];
  pending.clear();
  if (!work.length) return queue;
  queue = queue.then(async () => {
    const { accountKey } = await import('../js/config.js');
    const accounts = (await /** @type {any} */ (window).__yaiKit.storage.get('accounts')).accounts || [];
    for (const { list, key, added, removed } of work) {
      const account = accounts.find((one) => accountKey(one) === key);
      if (account?.id?.startsWith('navi-')) await writeBack(account, list, [...added.values()], [...removed.values()]);
    }
  }).catch((err) => console.error('[navi] not written back', err));
  return queue;
}

export function watchShare() {
  window.chrome.storage.onChanged.addListener((changes) => {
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
      const work = pending.get(name) || { list: match[1], key: match[2], added: new Map(), removed: new Map() };
      for (const item of added) { work.removed.delete(keyOf(item)); work.added.delete(keyOf(item)); work.added.set(keyOf(item), item); }
      for (const item of removed) { work.added.delete(keyOf(item)); work.removed.set(keyOf(item), item); }
      pending.set(name, work);
      clearTimeout(timer);
      // A star is rare and written at once; history waits.
      timer = window.setTimeout(flushShare, match[1] === 'favorites' ? 0 : 2000);
    }
  });
  document.addEventListener('visibilitychange', () => { if (document.hidden) flushShare(); });
}
