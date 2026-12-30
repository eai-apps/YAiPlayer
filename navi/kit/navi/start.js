// @ts-check
// Before the Kit theme starts, it takes over what the classic theme already has: the sources,
// the favourites and the history. The classic theme's storage is the one that counts when Kit
// opens; what is starred or watched in Kit is written back to it (share.js).

import { classify, shortHash } from '../js/m3u.js';
import { openClassic, classicDb } from './classic.js';
import { favoriteItems, recentItems, watchShare, flushShare } from './share.js';

const kit = /** @type {any} */ (window).__yaiKit;
const read = async (key, fallback) => (await kit.storage.get(key))[key] ?? fallback;

/** The account of a classic playlist, as the web player describes one; null when it has none. */
function accountOf(row) {
  const base = { id: `navi-${row._id}`, name: String(row.title || row.filename || ''), userAgent: String(row.userAgent || ''), epgUrl: '' };
  const guide = [].concat(row.epgUrls || []).find((url) => /^https?:/i.test(url));
  if (guide) base.epgUrl = guide;
  if (row.macAddress && row.portalUrl) {
    return { ...base, type: 'stalker', sourceMode: 'stalker', url: String(row.portalUrl), mac: String(row.macAddress).toUpperCase() };
  }
  if (row.serverUrl && row.username && row.password) {
    let server;
    try { server = new URL(/^https?:\/\//i.test(row.serverUrl) ? row.serverUrl : `http://${row.serverUrl}`); } catch { return null; }
    return {
      ...base, type: 'xtream', sourceMode: 'xtream', scheme: server.protocol.replace(':', ''), host: server.hostname,
      port: server.port || (server.protocol === 'https:' ? '443' : '80'), username: String(row.username), password: String(row.password),
    };
  }
  if (/^https?:\/\//i.test(row.url || '')) return { ...base, type: 'm3u', sourceMode: 'm3u', url: String(row.url) };
  // A playlist that came from a file has no address: it is served from the classic storage.
  if (row.sourceRawM3u || row.playlist?.items?.length) return { ...base, type: 'm3u', sourceMode: 'm3u', url: `${location.origin}/kit/local/${encodeURIComponent(row._id)}.m3u` };
  return null;
}

function visible(row, filter) {
  if (!filter) return true;
  const owner = filter.sourceProfiles?.[row._id];
  return !owner || owner === filter.activeProfileId || (filter.sharedSources || []).includes(row._id) || owner === filter.sharedProfileId;
}

const parsed = (key, fallback) => { try { return JSON.parse(localStorage.getItem(key) || '') ?? fallback; } catch { return fallback; } };

async function takeOver() {
  // Nothing to read when the classic theme has not been open since the last time: a playlist of
  // 100,000 channels takes seconds to read on an old box.
  const stamp = localStorage.getItem('navi-classic-used') || '';
  if (stamp && stamp === localStorage.getItem('navi-taken')) {
    const had = await read('accounts', []);
    if (had.length) return had;
  }
  const db = await classicDb();
  if (!db) return read('accounts', []);
  const filter = parsed('navi-account-filter', null);
  const found = [];
  await openClassic(db, async (row) => {
    if (!visible(row, filter)) return;
    const account = accountOf(row);
    if (!account) return;
    // One record at a time: a playlist of 100,000 channels is let go before the next is read.
    found.push({
      account, used: Date.parse(row.lastUsage || '') || 0,
      favorites: favoriteItems(row, account, { classify, shortHash }),
      recents: recentItems(row, account, { classify, shortHash }),
    });
  });
  if (!found.length) return [];
  const { accountKey } = await import('../js/config.js');
  const accounts = found.map((entry) => entry.account);
  const writes = { accounts };
  for (const entry of found) {
    const key = accountKey(entry.account);
    // Series, episodes and groups starred here have no place in the classic theme: they stay.
    const own = (await read(`favorites:${key}`, [])).filter((item) => item.k !== 0 && item.k !== 1);
    writes[`favorites:${key}`] = [...entry.favorites, ...own];
    const before = await read(`recents:${key}`, []);
    const merged = new Map();
    for (const item of [...before, ...entry.recents]) {
      const at = `${item.k}:${item.id}`;
      const had = merged.get(at);
      if (!had || (item.watchedAt || 0) > (had.watchedAt || 0)) merged.set(at, { ...had, ...item });
    }
    writes[`recents:${key}`] = [...merged.values()].sort((a, b) => (b.watchedAt || 0) - (a.watchedAt || 0)).slice(0, 100);
  }
  const current = await read('config', null);
  const latest = found.reduce((best, entry) => (entry.used > best.used ? entry : best), found[0]);
  const same = current && accounts.find((account) => account.id === current.id);
  writes.config = same ? { ...current, ...same } : latest.account;
  await kit.storage.set(writes);
  localStorage.setItem('navi-taken', stamp);
  return accounts;
}

/** A file playlist as the text a provider would have sent. */
kit.serve((address) => {
  const match = /\/kit\/local\/([^/?]+)\.m3u$/.exec(address);
  if (!match || !address.startsWith(location.origin)) return null;
  return classicDb().then(async (db) => {
    let row = null;
    if (db) await openClassic(db, async (found) => { row = found; }, decodeURIComponent(match[1]));
    if (!row) return new Response('', { status: 404 });
    const quoted = (value) => String(value || '').replace(/["\r\n]/g, ' ');
    const text = row.sourceRawM3u || ['#EXTM3U', ...(row.playlist?.items || []).map((item) => `#EXTINF:-1 tvg-id="${quoted(item.tvg?.id)}" tvg-name="${quoted(item.tvg?.name)}" tvg-logo="${quoted(item.tvg?.logo)}" group-title="${quoted(item.group?.title)}",${String(item.name || '').replace(/[\r\n]/g, ' ')}\n${item.url}`)].join('\n');
    return new Response(text, { headers: { 'content-type': 'audio/x-mpegurl' } });
  });
});

const NOTES = {
  en: 'Sources are added and changed in the classic theme.',
  ru: 'Источники добавляются и меняются в классической теме.',
  de: 'Quellen werden im klassischen Design hinzugefügt und geändert.',
  uk: 'Джерела додаються та змінюються в класичній темі.',
};

const WORDS = {
  en: ['No sources yet', 'Add one in the classic theme and it appears here by itself.', 'Add a source', 'Classic theme', 'Sources and account'],
  ru: ['Источников пока нет', 'Добавьте источник в классической теме, и он сам появится здесь.', 'Добавить источник', 'Классическая тема', 'Источники и кабинет'],
  de: ['Noch keine Quellen', 'Fügen Sie eine im klassischen Design hinzu, sie erscheint dann hier von selbst.', 'Quelle hinzufügen', 'Klassisches Design', 'Quellen und Konto'],
  uk: ['Джерел поки немає', 'Додайте джерело в класичній темі, і воно саме з’явиться тут.', 'Додати джерело', 'Класична тема', 'Джерела та кабінет'],
};
const lang = WORDS[String(localStorage.getItem('navi-lang') || navigator.language).slice(0, 2)] ? String(localStorage.getItem('navi-lang') || navigator.language).slice(0, 2) : 'en';
const words = WORDS[lang];

/** To the classic theme: for this run of the app only (its settings), or for good. */
function toClassic(path, keep) {
  if (keep) sessionStorage.setItem('navi-classic', '1');
  else localStorage.setItem('navi-theme', 'classic');
  // What was starred or watched a moment ago is written first.
  flushShare().catch(() => {}).then(() => location.assign(path));
}

function barButtons() {
  const anchor = document.getElementById('btn-settings');
  if (!anchor) return;
  const make = (id, label, icon, press) => {
    const button = document.createElement('button');
    button.type = 'button';
    button.id = id;
    button.className = 'ghost icon-button';
    button.setAttribute('aria-label', label);
    button.title = label;
    button.innerHTML = `<svg viewBox="0 0 20 20" aria-hidden="true"><path d="${icon}"/></svg>`;
    button.addEventListener('click', press);
    anchor.before(button);
  };
  make('btn-navi-sources', words[4], 'M3 5h14M3 10h14M3 15h9M15 13v5M12.500 15.500h5', () => toClassic('/workspace/sources', true));
  make('btn-navi-classic', words[3], 'M3 4h14v12H3zM8 4v12', () => toClassic('/', false));
}

function settingsNote() {
  const panel = document.getElementById('panel-connection');
  if (!panel) return;
  const box = document.createElement('div');
  box.className = 'navi-note';
  const text = document.createElement('p');
  text.textContent = NOTES[lang];
  const button = document.createElement('button');
  button.type = 'button';
  button.className = 'ghost';
  button.textContent = words[4];
  button.addEventListener('click', () => toClassic('/workspace/sources', true));
  box.append(text, button);
  panel.append(box);
}

function nothingYet() {
  const box = document.createElement('div');
  box.className = 'navi-empty';
  for (const [tag, text] of [['h1', words[0]], ['p', words[1]]]) {
    const node = document.createElement(tag);
    node.textContent = text;
    box.append(node);
  }
  for (const [index, press] of [[2, () => toClassic('/workspace/sources', true)], [3, () => toClassic('/', false)]]) {
    const button = document.createElement('button');
    button.type = 'button';
    button.className = index === 2 ? 'primary' : 'ghost';
    button.textContent = words[/** @type {number} */ (index)];
    button.addEventListener('click', /** @type {() => void} */ (press));
    box.append(button);
  }
  document.body.replaceChildren(box);
  box.querySelector('button')?.focus();
  document.documentElement.classList.add('navi-ready');
}

/** The app's keys: Back and Menu are not keys of the page's, the app says them. */
function appKeys() {
  /** @type {any} */ (window).__tvShell = {
    back() {
      if (document.fullscreenElement) { document.exitFullscreen(); return true; }
      // A popover closes itself on a real Escape only.
      const pops = document.querySelectorAll(':popover-open');
      if (pops.length) { /** @type {HTMLElement} */ (pops[pops.length - 1]).hidePopover(); return true; }
      if (!document.getElementById('btn-settings')) { toClassic('/', false); return true; }
      // A dialog too is closed by a real Escape only; it is asked first, as the browser would
      // ask it (the settings hold on to unsaved changes that way).
      const dialogs = document.querySelectorAll('dialog[open]');
      if (dialogs.length) {
        const top = /** @type {HTMLDialogElement} */ (dialogs[dialogs.length - 1]);
        if (top.dispatchEvent(new Event('cancel', { cancelable: true }))) top.close();
        return true;
      }
      const at = document.activeElement || document.body;
      at.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', code: 'Escape', bubbles: true, cancelable: true }));
      return true;
    },
    menu() { document.getElementById('btn-settings')?.click(); },
    media() {},
    nowPlaying() {},
  };
}

async function start() {
  sessionStorage.removeItem('navi-classic');
  // Said at once: a very large playlist may take longer to take over than the app waits for a page.
  appKeys();
  kit.say('onReady');
  let accounts = [];
  try {
    accounts = await takeOver();
  } catch (err) {
    console.error('[navi] the classic sources could not be read', err);
    accounts = await read('accounts', []);
  }
  // The language is the classic theme's; the other settings are the web player's own.
  const settings = await read('settings', {});
  await kit.storage.set({ settings: { theme: 'dark', ...settings, lang } });
  if (!accounts.length) { nothingYet(); return; }
  watchShare();
  barButtons();
  settingsNote();
  await import('../js/app.js');
  document.documentElement.classList.add('navi-ready');
}

start();
