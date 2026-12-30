// @ts-check
// Before the Kit theme starts, it asks the app for its sources, favourites and history. The
// app's records are the ones that count; what is starred or watched here is told to it (share.js).

import { classify, shortHash } from '../js/m3u.js';
import { favoriteItems, recentItems, watchShare } from './share.js';

const kit = /** @type {any} */ (window).__yaiKit;
const read = async (key, fallback) => (await kit.storage.get(key))[key] ?? fallback;

/** The account of one of the app's playlists, as the web player describes one; null when it has none. */
function accountOf(row) {
  const base = { id: `desk-${row._id}`, name: String(row.title || ''), userAgent: String(row.userAgent || ''), epgUrl: '' };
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
  // A playlist that came from a file has no address: the app hands out its text.
  if (row.fromFile) return { ...base, type: 'm3u', sourceMode: 'm3u', url: `${location.origin}/kit/local/${encodeURIComponent(row._id)}.m3u` };
  return null;
}

/** A file playlist as the text a provider would have sent. */
kit.serve((address) => {
  const match = /\/kit\/local\/([^/?]+)\.m3u$/.exec(address);
  if (!match || !address.startsWith(location.origin)) return null;
  return kit.ask('fileText', decodeURIComponent(match[1])).then((text) => (text
    ? new Response(text, { headers: { 'content-type': 'audio/x-mpegurl' } })
    : new Response('', { status: 404 })));
});

const WORDS = {
  en: ['No sources yet', 'Add one in the classic theme and it appears here by itself.', 'Add a source', 'Classic theme', 'Sources and account', 'Sources are added and changed in the classic theme.'],
  ru: ['Источников пока нет', 'Добавьте источник в классической теме, и он сам появится здесь.', 'Добавить источник', 'Классическая тема', 'Источники и кабинет', 'Источники добавляются и меняются в классической теме.'],
  de: ['Noch keine Quellen', 'Fügen Sie eine im klassischen Design hinzu, sie erscheint dann hier von selbst.', 'Quelle hinzufügen', 'Klassisches Design', 'Quellen und Konto', 'Quellen werden im klassischen Design hinzugefügt und geändert.'],
  uk: ['Джерел поки немає', 'Додайте джерело в класичній темі, і воно саме з’явиться тут.', 'Додати джерело', 'Класична тема', 'Джерела та кабінет', 'Джерела додаються та змінюються в класичній темі.'],
};
let words = WORDS.en;

/** To the classic theme: to its sources for now, or for good. */
const toClassic = (where) => kit.say('toClassic', where);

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
  make('btn-desk-sources', words[4], 'M3 5h14M3 10h14M3 15h9M15 13v5M12.500 15.500h5', () => toClassic('sources'));
  make('btn-desk-classic', words[3], 'M3 4h14v12H3zM8 4v12', () => toClassic('classic'));
}

function settingsNote() {
  const panel = document.getElementById('panel-connection');
  if (!panel) return;
  const box = document.createElement('div');
  box.className = 'navi-note';
  const text = document.createElement('p');
  text.textContent = words[5];
  const button = document.createElement('button');
  button.type = 'button';
  button.className = 'ghost';
  button.textContent = words[4];
  button.addEventListener('click', () => toClassic('sources'));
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
  for (const [index, where] of /** @type {const} */ ([[2, 'sources'], [3, 'classic']])) {
    const button = document.createElement('button');
    button.type = 'button';
    button.className = index === 2 ? 'primary' : 'ghost';
    button.textContent = words[index];
    button.addEventListener('click', () => toClassic(where));
    box.append(button);
  }
  document.body.replaceChildren(box);
  box.querySelector('button')?.focus();
  document.documentElement.classList.add('navi-ready');
}

/** What the app has, written the way the web player keeps it. */
async function takeOver(state) {
  localStorage.setItem('xtream-favorites', JSON.stringify(state.xtreamFavorites));
  localStorage.setItem('xtream-recent-items', JSON.stringify(state.xtreamRecents));
  localStorage.setItem('xtream-collection-items', JSON.stringify(state.xtreamItems));
  const found = [];
  for (const row of state.rows) {
    const account = accountOf(row);
    if (!account) continue;
    found.push({
      account, used: Date.parse(row.lastUsage || '') || 0,
      favorites: favoriteItems(row, account, { classify, shortHash }),
      recents: recentItems(row, account, { classify, shortHash }),
    });
  }
  const accounts = found.map((entry) => entry.account);
  const writes = { accounts };
  if (!found.length) { await kit.storage.set(writes); return accounts; }
  const { accountKey } = await import('../js/config.js');
  for (const entry of found) {
    const key = accountKey(entry.account);
    // Series, episodes and groups starred here have no place in the classic theme: they stay.
    const own = (await read(`favorites:${key}`, [])).filter((item) => item.k !== 0 && item.k !== 1);
    writes[`favorites:${key}`] = [...entry.favorites, ...own];
    const before = (await read(`recents:${key}`, [])).filter((item) => item.k !== 0 && item.k !== 1);
    writes[`recents:${key}`] = [...entry.recents, ...before].sort((a, b) => (b.watchedAt || 0) - (a.watchedAt || 0)).slice(0, 100);
  }
  const current = await read('config', null);
  const latest = found.reduce((best, entry) => (entry.used > best.used ? entry : best), found[0]);
  const same = current && accounts.find((account) => account.id === current.id);
  writes.config = same ? { ...current, ...same } : latest.account;
  await kit.storage.set(writes);
  return accounts;
}

async function start() {
  const state = await kit.ask('state');
  const lang = WORDS[state.lang] ? state.lang : 'en';
  words = WORDS[lang];
  let accounts = [];
  try {
    accounts = await takeOver(state);
  } catch (err) {
    console.error('[kit] the sources could not be read', err);
    accounts = await read('accounts', []);
  }
  // The language is the app's; the other settings are the web player's own.
  const settings = await read('settings', {});
  await kit.storage.set({ settings: { theme: 'dark', ...settings, lang } });
  if (!accounts.length) { nothingYet(); return; }
  watchShare();
  barButtons();
  settingsNote();
  await import('../js/app.js');
  document.documentElement.classList.add('navi-ready');
  kit.say('onReady');
}

start();
