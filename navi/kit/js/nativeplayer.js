// @ts-check
// In Navi the picture is the app's own player (ExoPlayer or MPV), the same full screen one the
// other theme uses: the page hands it a stream and hears how it ended. This stands in place of
// the web player's line to its Android app and keeps its names, so the rest of the page is as it
// was. What that app could and this cannot (a second picture, controls laid over the page) says no.

import { noteEnded, notePlace, startAutoNext } from './nextepisode.js';
import { playback, playItem } from './playing.js';
import { playerLayout, state } from './state.js';
import { leavePlayback } from './tracksui.js';
import { el } from './dom.js';
import { t } from './i18n.js';

/** @type {{ id: string, item: any, spec: any, tried: boolean, favorites: boolean } | null} */
let showing = null;

export function pageShares() {}
export function nativeYield() { return false; }
export const nativePlaying = () => Boolean(showing);
export const nativeRunning = () => (showing ? true : null);
export const nativePlace = () => null;
export function nativeSeek() { return false; }
export const nativeSize = () => null;
export const nativeStats = () => null;
export function nativeQuality() { return false; }
export function nativeToggle() { return false; }
export function nativePip() { return false; }
export function nativeLook() {}
export function onSecondPicture() {}
export function secondOrPlay() { return false; }
export function secondLeft() {}
export function sayPictureSound() {}

const newId = () => (crypto.randomUUID ? crypto.randomUUID()
  : '10000000-1000-4000-8000-100000000000'.replace(/[018]/g, (c) => (Number(c) ^ (crypto.getRandomValues(new Uint8Array(1))[0] & (15 >> (Number(c) / 4)))).toString(16)));

/** What the stream is asked with: the list's own headers and the portal's. */
function headersOf(spec, url) {
  const kit = /** @type {any} */ (window).__yaiKit;
  const out = {};
  for (const [name, value] of Object.entries(kit.headersFor(url))) out[name.toLowerCase()] = value;
  const own = spec.headers || {};
  if (own.userAgent) out['user-agent'] = own.userAgent;
  if (own.referrer) out.referer = own.referrer;
  if (!out['user-agent'] && state.config.userAgent) out['user-agent'] = state.config.userAgent;
  return out;
}

function send(spec, engine) {
  const url = spec.url;
  const path = (() => { try { return new URL(url).pathname.toLowerCase(); } catch { return ''; } })();
  /** @type {any} */ (window).__yaiKit.say('playNative', showing.id, {
    url,
    title: (el.nowTitle.textContent || '').slice(0, 300),
    ...(engine ? { engine } : { fallback: true }),
    hls: /\.(m3u8|m3u)$/.test(path),
    dash: path.endsWith('.mpd'),
    live: Boolean(spec.live),
    requiresFreshStreamUrl: Boolean(spec.live && spec.relink),
    startTime: spec.live ? 0 : spec.startAt || 0,
    headers: headersOf(spec, url),
    captions: Boolean(spec.subtitleLang && spec.subtitleLang !== 'off'),
    volume: 1,
    audibleVolume: 1,
  });
}

/** Handed to the app's player: true when it was. */
export function nativeOrPlay(item, spec) {
  if (!(/** @type {any} */ (window).TvShell) || !/^https?:\/\//i.test(spec.url || '')) return false;
  playback.stop();
  state.playbackInfoLoading = false;
  el.overlay.hidden = true;
  // Zapping inside the favourites stays among them, also after the list behind has changed.
  const favorites = showing ? showing.favorites : state.tab === 'fav';
  showing = { id: newId(), item, spec, tried: false, favorites };
  send(spec, '');
  return true;
}

export function nativeLeft() {
  if (!showing) return;
  const { id } = showing;
  showing = null;
  /** @type {any} */ (window).__yaiKit.say('stopNative', id);
}

const same = (a, b) => a.k === b.k && String(a.id) === String(b.id);

/** The channels up and down goes through: the list on screen, or the favourites. */
function zapList(item, favorites) {
  const live = (list) => list.filter((entry) => entry && entry.k === 0);
  const starred = live([...state.favorites.values()]);
  if (favorites && starred.some((entry) => same(entry, item))) return starred;
  const rows = live(state.rows);
  if (rows.some((entry) => same(entry, item))) return rows;
  return starred.some((entry) => same(entry, item)) ? starred : rows;
}

/** Channel up (1) or down (-1): round the list, so the app's player is never left waiting at its end. */
export function zap(step) {
  if (!showing || !showing.spec.live) return;
  const list = zapList(showing.item, showing.favorites);
  const at = list.findIndex((entry) => same(entry, showing.item));
  // With nowhere to go (one favourite) the same channel is answered: the app's player waits for one.
  const next = at < 0 || list.length < 2 ? showing.item : list[(at + step + list.length) % list.length];
  const row = state.rows.findIndex((entry) => entry && same(entry, next));
  if (row >= 0) state.cursor = row;
  playItem(next);
}

window.addEventListener('yai-shell-channel-change', (event) => zap(/** @type {any} */ (event).detail === 'up' ? 1 : -1));

window.addEventListener('yaiplayer:android-playback-result', (event) => {
  const { id, result } = /** @type {any} */ (event).detail || {};
  if (!showing || id !== showing.id) return;
  const { item, spec } = showing;
  if (result?.zap) { zap(result.zap === 'up' ? 1 : -1); return; }
  // The first engine could not: the other one gets the same stream, once.
  if (result && (result.switchEngine || result.failed) && !showing.tried) {
    showing.tried = true;
    if (!spec.live && result.positionMs > 0) spec.startAt = Math.floor(result.positionMs / 1000);
    showing.id = newId();
    send(spec, result.engine === 'mpv' ? 'exo' : 'mpv');
    return;
  }
  if (result && item.k !== 0 && result.durationMs > 0) {
    if (result.ended) noteEnded(item);
    else notePlace(item, result.positionMs / 1000, result.durationMs / 1000);
  }
  showing = null;
  const next = result?.ended && item.k === 3 && state.settings.autoNext;
  Promise.resolve(next && startAutoNext(item, leavePlayback)).then((counting) => {
    if (counting || showing) return;
    leavePlayback();
    playerLayout.showBrowse();
    if (!result || (result.failed && !result.started)) /** @type {any} */ (window).__yaiKit.say('toast', t('player.failed'));
  });
});
