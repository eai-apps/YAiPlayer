// @ts-check
// The tracks while watching: the subtitle and audio selectors, the
// languages they remember, the subtitles' look and size, the picture's
// size, and leaving playback for the empty player.
//
// Moved out of app.js. It takes the player's state, and the parts app.js
// builds, from js/state.js; what runs while the modules load here uses only
// js/dom.js; everything else waits until the player calls in.

import { resetChannelFilters } from './listfilters.js';
import { caretWelcome } from './caret.js';
import { $, el, $input, $select } from './dom.js';
import { SCALE_BASE, stepScale, subtitleLook } from './subdisplay.js';
import { label as audioLabel } from './audio.js';
import { closeGuide, grid, guideOpen } from './guideui.js';
import { duration, wholePercent } from './format.js';
import { t, localeTag } from './i18n.js';
import { newPlayRun, playback, renderNowLogo, renderNowSub, showOverlayActions } from './playing.js';
import { rememberSubtitleLanguage, toggleMoreMenu } from './playercontrols.js';
import { renderIdleOverlay } from './languageui.js';
import { renderInfoStrip } from './infostrip.js';
import { shortLanguage } from './lang.js';
import { homeGroup } from './name.js';
import { toast } from './toast.js';
import * as store from './config.js';
import { activateTab, browserTags, chosenCountries, mediaFilters, playerLayout, renderSidebar, selectGroup, state, updateAddress, updatePlayerLayout, visibleGroups, vlist } from './state.js';
import { nativeLook, nativeQuality, nativeSize } from './nativeplayer.js';
import { cancelAutoNext, renderStatBadge } from './nextepisode.js';
import { closeSecond } from './secondui.js';

/**
 * The subtitle selector. The list comes from the demuxer as soon as the file
 * header has been read, and the same call returns when the track changes —
 * including when the change was made from the browser's own subtitle menu.
 *
 * @param {object[]} tracks the tracks, empty when the file has no subtitles
 * @param {number|null} active the number of the visible track
 */
export function renderSubtitles(tracks, active) {
  const list = tracks || [];
  const select = el.subs;
  // The same list arrives again when only the selection changed: the menu
  // is not rebuilt needlessly under the viewer's nose.
  if (list !== state.subtitles) {
    state.subtitles = list;
    select.hidden = !list.length;
    el.sublook.hidden = !list.length;
    if (!list.length) toggleSubtitleLook(false);
    const options = [];
    if (list.length) {
      const off = document.createElement('option');
      off.value = 'off';
      off.textContent = t('player.subs.off');
      options.push(off);
    }
    // "No subtitles" first, then the tracks in alphabetical order by what
    // each reads as, as the sound tracks are below.
    const order = new Intl.Collator(localeTag());
    for (const track of [...list].sort((a, b) => order.compare(a.label, b.label))) {
      const option = document.createElement('option');
      option.value = String(track.number);
      option.textContent = track.label;
      option.title = `${track.language} (${track.format})`;
      options.push(option);
    }
    select.replaceChildren(...options);
  }
  select.value = active == null ? 'off' : String(active);
}

/* ---------------------------------------------------------- audio track */

/**
 * The audio selector. Shown only when there is a choice to make: one track
 * is not a decision, and a file with nothing playable has no selector
 * either — the details say what it holds instead.
 *
 * The name is built here rather than in the engine, so that a change of
 * interface language relabels the tracks without touching playback.
 *
 * @param {object[]} tracks the playable audio tracks, in the file's order
 * @param {number|null} active the number of the track in play
 */
export function renderAudio(tracks, active) {
  const list = tracks || [];
  state.activeAudio = list.find((track) => track.number === active) || null;
  const select = el.audio;
  if (list !== state.audioTracks) {
    state.audioTracks = list;
    select.hidden = list.length < 2;
    // In alphabetical order by what each reads as: a film with twenty
    // sound tracks lists them as its file happens to, and a language was
    // found by reading them all. The a key still steps in the file's order.
    const order = new Intl.Collator(localeTag());
    select.replaceChildren(...list.map((track) => {
      const option = document.createElement('option');
      option.value = String(track.number);
      option.textContent = audioLabel(track);
      option.title = `${track.language} (${track.codec || '?'})`;
      return option;
    }).sort((a, b) => order.compare(a.textContent, b.textContent)));
  }
  if (active != null) select.value = String(active);
}

/* ----------------------------------------------------- the picture's size */

/**
 * The selector of the picture's size, on a stream sent in several. The
 * best comes first and says which it now is: it may have come down a size
 * for the connection's sake (js/quality.js).
 * @param {string[]} list the sizes as they are read, the largest first
 * @param {string|null} chosen the viewer's own, or null for the best
 * @param {string|null} active the one that plays
 */
export function renderQuality(list, chosen, active) {
  state.qualities = { list, chosen, active };
  el.quality.hidden = list.length < 2;
  const option = (value, text) => new Option(text, value);
  el.quality.replaceChildren(...(list.length < 2 ? [] : [
    option('', `${t('player.quality.best')} (${chosen ? list[0] : active})`), ...list.map((name) => option(name, name))]));
  if (list.length > 1) el.quality.value = chosen && list.includes(chosen) ? chosen : '';
}

export function chooseQuality() {
  const label = el.quality.value || null;
  if (!nativeQuality(label)) playback.quality?.choose(label);
}

/** The viewer's choice from the selector: play the track, keep the language. */
export function chooseAudio() {
  const number = Number(el.audio.value);
  playback.selectAudio(number);
  rememberAudioLanguage(number);
}

/**
 * The a key steps to the next track. The eye is on the picture rather than
 * on the selector then, so the name is said out loud.
 */
export function cycleAudio() {
  const list = state.audioTracks;
  if (list.length < 2) return;
  const at = list.findIndex((track) => String(track.number) === el.audio.value);
  const next = list[(at + 1) % list.length];
  el.audio.value = String(next.number);
  chooseAudio();
  toast(audioLabel(next));
}

/**
 * The language is kept for the coming episodes, as it is for the
 * subtitles. A track whose language the file does not state answers no
 * choice in the next file, so the setting is left as it was.
 */
async function rememberAudioLanguage(number) {
  const track = state.audioTracks.find((t) => t.number === number);
  if (!track) return;
  const language = shortLanguage(track.language);
  if (language === 'und' || state.settings.audioLang === language) return;
  state.settings = await store.saveSettings({ audioLang: language });
}

/** The viewer's choice from the selector: show the track, keep the language. */
export function chooseSubtitle() {
  const value = el.subs.value;
  const number = value === 'off' ? null : Number(value);
  playback.selectSubtitle(number);
  rememberSubtitleLanguage(number);
}

/**
 * The look of the subtitles — the style and the size. The CSS reads both
 * from the body attributes (see css/playback.css), and the settings dialog shows
 * the same choice, preview included.
 */
// The same two controls exist twice: in the settings, where a preview
// stands in for the picture, and over the picture itself under the
// player's Aa button. The dialog renders its draft in a separate preview.
const LOOK_FORMS = ['f', 'p'];

/** A size as the slider says it: 100 % is the size the picture asks for. */
const sizeText = (scale) => wholePercent(scale / 100);

/** One form's size and height controls: the sliders, what they say, and the ways back to the defaults. */
export function showSubtitleSize(form, look) {
  $input(`${form}-subsize`).value = String(look.scale);
  $(`${form}-subsize-value`).textContent = sizeText(look.scale);
  $input(`${form}-sublift`).value = String(look.lift);
  $(`${form}-sublift-value`).textContent = sizeText(look.lift);
}

/** The look as one form's controls hold it. */
export const lookOf = (form) => ({ subtitleStyle: $input(`${form}-substyle`).value, subtitleScale: Number($input(`${form}-subsize`).value), subtitleScaleBase: SCALE_BASE, subtitleLift: Number($input(`${form}-sublift`).value) });

export function applySubtitleLook(settings) {
  const look = subtitleLook(settings);
  document.body.dataset.substyle = look.style;
  document.body.style.setProperty('--sub-scale', String(look.scale / 100));
  document.body.style.setProperty('--sub-lift', String(look.lift / 100));
  // The app's own player draws a stream's own subtitles itself.
  nativeLook(settings);
  for (const form of LOOK_FORMS) {
    $input(`${form}-substyle`).value = look.style;
    showSubtitleSize(form, look);
  }
}

/**
 * The player's Aa adjustment applies immediately. Dialog adjustments
 * use previewSetupLook and wait for Save.
 */
export async function chooseSubtitleLook(form) {
  const patch = lookOf(form);
  applySubtitleLook(patch);
  state.settings = await store.saveSettings(patch);
}

/**
 * What is on the picture let go of, and the empty player's page in its
 * place: the paused film's place kept for Continue watching, the details,
 * the title and the address cleared.
 */
/**
 * The picture's own shape, once the video knows it: the box is then as
 * tall as the picture and no taller, rather than black bands above and
 * below it, and the details under it get the room (.videowrap.sized in
 * css/playback.css). Back to filling the column when nothing plays.
 */
export function sizePicture() {
  // The app's own player has the picture (js/nativeplayer.js): its shape.
  const held = nativeSize();
  const w = held ? held.width : el.video.videoWidth, h = held ? held.height : el.video.videoHeight;
  // Two pictures side by side are twice as wide as one (js/secondui.js).
  const across = el.videowrap.classList.contains('split') ? 2 : 1;
  el.videowrap.classList.toggle('sized', Boolean(state.playing));
  // Until the picture says its shape — while connecting, between two
  // channels — the box keeps the last shape, or television's, so that it
  // does not fill the column for a moment and then jump.
  if (state.playing && w > 0 && h > 0) el.videowrap.style.setProperty('--pic-ratio', `${w * across} / ${h}`);
  else if (!el.videowrap.style.getPropertyValue('--pic-ratio')) el.videowrap.style.setProperty('--pic-ratio', '16 / 9');
  placeDetails();
}

// The details' column beside the picture, in rem: wide enough for the
// cover, the facts and a line of names to read as a page (at 18 rem the
// names broke after every word), and no wider than a column reads well.
const DETAILS_MIN_REM = 26;
const DETAILS_MAX_REM = 40;
// The share of the stage's height the picture must fill beside its details.
// At 0.8 a window 1,000 px high changed over at 2,300 px of width; at 0.6
// it does at about 1,985, where the picture is already a quarter taller
// beside its details than over them (607 px against 485 at 2,100).
const BESIDE_FILLS = 0.6;

/**
 * Where the details stand: under the picture, or in a column of their own
 * beside it. Whichever leaves the picture taller: a window of 2,500 by
 * 1,000 gave the picture black bands of 370 px either side and the details
 * a strip of four lines under it, to be scrolled, while a column beside it
 * has the stage's whole height and costs the picture little or nothing.
 * In a window of a laptop's shape the picture fills the width and the
 * details stay under it as before (css/details.css).
 */
function placeDetails() {
  const stage = el.videowrap.parentElement;
  if (!stage) return;
  const ratio = el.videowrap.style.getPropertyValue('--pic-ratio').split('/').map(Number);
  const shape = ratio[0] > 0 && ratio[1] > 0 ? ratio[0] / ratio[1] : 16 / 9;
  const taken = [...stage.children].filter((child) => child !== el.videowrap && child !== el.infostrip && getComputedStyle(child).position !== 'absolute')
    .reduce((sum, child) => sum + /** @type {HTMLElement} */ (child).offsetHeight, 0);
  const rem = parseFloat(getComputedStyle(document.documentElement).fontSize) || 16;
  const room = stage.clientHeight - taken;
  const width = stage.clientWidth;
  // As wide as the picture at its full height leaves, within the two bounds.
  const details = Math.round(Math.min(DETAILS_MAX_REM * rem, Math.max(DETAILS_MIN_REM * rem, width - room * shape)));
  const tallBeside = Math.min(room, (width - details) / shape);
  // Under the picture the details take what they hold, and the picture
  // gives way down to half the column (css/details.css): measured with
  // the details under it, as a channel's two lines and a film's page ask
  // for very different heights.
  const was = stage.classList.contains('beside');
  stage.classList.remove('beside');
  const need = el.infostrip.scrollHeight;
  stage.classList.toggle('beside', was);
  const tallUnder = Math.min(width / shape, Math.max(room - need, Math.min(240, room / 2)));
  const beside = Boolean(state.playing) && !el.infostrip.hidden && el.videowrap.classList.contains('sized')
    && !el.videowrap.classList.contains('split') && !el.videowrap.matches(':fullscreen, .full')
    && !document.querySelector('main.guide') && room > 0
    // By a margin, so that a window dragged across the line does not flip at every pixel.
    && tallBeside > tallUnder + (was ? 0 : 24)
    // And only where the picture then takes most of the column's height:
    // at 1,920 by 1,000 it was 50 px taller beside its details than over
    // them, with a blank 400 px under it, and stays as it was.
    && tallBeside >= room * BESIDE_FILLS;
  stage.classList.toggle('beside', beside);
  if (beside) stage.style.setProperty('--beside-w', `${width - details}px`);
}
// The stage's own size, and the details coming and going, decide it again.
new ResizeObserver(placeDetails).observe(el.videowrap.parentElement);
new MutationObserver(placeDetails).observe(el.infostrip, { attributes: true, attributeFilter: ['hidden', 'class'] });
new MutationObserver(placeDetails).observe(el.videowrap, { attributes: true, attributeFilter: ['class'] });
el.video.addEventListener('loadedmetadata', sizePicture);
el.video.addEventListener('resize', sizePicture);
el.video.addEventListener('emptied', sizePicture);

export function leavePlayback() {
  const item = state.playing;
  if (item && item.k !== 0 && state.settings.resumeEnabled) {
    const { currentTime, duration: total } = el.video;
    if (Number.isFinite(total) && total > 0 && currentTime >= 20 && currentTime < total * 0.96) {
      const key = `${item.k}:${item.id}`;
      state.resume.set(key, { position: currentTime, duration: total, at: Date.now() });
      store.setResume(key, state.resume.get(key));
    }
  }
  cancelAutoNext();
  newPlayRun();
  playback.stop();
  closeSecond();
  state.playing = null;
  sizePicture();
  state.playingSpec = null;
  state.catchup = null;
  state.playbackInfoLoading = false;
  state.subtitleInfo = null;
  renderSubtitles([], null);
  renderAudio([], null);
  renderQuality([], null, null);
  $('btn-live').hidden = true;
  el.nowTitle.textContent = '';
  el.nowTitle.removeAttribute('title');
  renderNowLogo(null);
  renderNowSub();
  renderInfoStrip();
  renderStatBadge();
  if (guideOpen) grid.setPlaying(null);
  el.overlay.hidden = false;
  el.overlay.classList.remove('loading');
  showOverlayActions(null);
  renderIdleOverlay();
  updatePlayerLayout();
  updateAddress();
  vlist.refresh();
}

/**
 * The logo: back to the start. The channels, the first country chosen (or
 * the one the channels were last on, when none is), its first topic and
 * the top of its list; the search, the filters, the guide and any page
 * opened from the list are cleared — and what is playing stops, for the
 * empty player's page: the picks, what was left halfway and the channels
 * watched last. A home button that left the film running led nowhere the
 * eye could see, the start page showing only when nothing plays. Nothing
 * is lost by it: a film's place is kept and heads Continue watching, a
 * channel is the first of the start page's History, each a click from playing again,
 * and the account's one connection is let go at once.
 */
export async function goHome() {
  if (guideOpen) closeGuide();
  playerLayout.showHome();
  if (state.playing) leavePlayback();
  mediaFilters.resetAll();
  // Already on the channels of the same country, the list is drawn again
  // only for this: it stayed narrowed to the favourites under a box ticked off.
  const narrowed = resetChannelFilters();
  state.categoryFilter = '';
  el.categoryFilter.value = '';
  const groups = visibleGroups('live');
  const group = chosenCountries() ? groups[0]?.name
    : (groups.some((g) => g.name === state.lastGroup.live) ? state.lastGroup.live : homeGroup(groups, browserTags())) ?? null;
  // From another tab activateTab draws the list already, without the filter.
  const wasLive = state.tab === 'live';
  if (!wasLive) await activateTab('live');
  if (state.group !== group || state.sub || state.detail || state.query || (narrowed && wasLive)) await selectGroup(group);
  else renderSidebar();
  // Again: a tab chosen on the way asks for the list (activateTab), and
  // from Films, Series or History the logo then showed the channels'
  // list instead of the start page. Asked first as well, so that a window
  // of one pane does not show the list in between.
  playerLayout.showHome();
  state.cursor = -1;
  el.list.scrollTop = 0;
}

/** + and − while watching: a step larger or smaller, said in a message. */
export async function stepSubtitleSize(direction) {
  const look = subtitleLook(state.settings);
  const scale = stepScale(look.scale, direction);
  if (scale === look.scale) return;
  applySubtitleLook({ subtitleStyle: look.style, subtitleScale: scale, subtitleScaleBase: SCALE_BASE, subtitleLift: look.lift });
  toast(t('subs.size.now', { size: sizeText(scale) }));
  state.settings = await store.saveSettings({ subtitleScale: scale });
}

/**
 * How far the subtitles rise for the look's panel (css/playback.css,
 * --look-lift): to the panel's top where it lies over the picture, and not
 * at all where it stands beside or under it. Measured when the panel
 * opens and when the window changes under it (a phone turned).
 */
function liftForLook() {
  if (el.sublookPop.hidden) { el.videowrap.style.removeProperty('--look-lift'); return; }
  const pop = el.sublookPop.getBoundingClientRect(), picture = el.videowrap.getBoundingClientRect();
  const apart = pop.right <= picture.left || pop.left >= picture.right || pop.top >= picture.bottom || pop.bottom <= picture.top;
  el.videowrap.style.setProperty('--look-lift', `${apart ? 0 : Math.round(picture.bottom - pop.top) + 6}px`);
}
addEventListener('resize', liftForLook);

/**
 * The look over the picture. Opened from the player's row, closed by a
 * click outside it, by Esc, or by the button again — the same ways the
 * settings dialog closes.
 */
export function toggleSubtitleLook(open) {
  const show = open ?? el.sublookPop.hidden;
  if (show) toggleMoreMenu(false);
  el.sublookPop.hidden = !show;
  el.sublook.setAttribute('aria-expanded', String(show));
  // The subtitles rise out of its way, as they do for the browser's own
  // controls: a popover that covered the text it is there to size would be
  // no use at all.
  el.videowrap.classList.toggle('looking', show);
  liftForLook();
  // Not under a finger (js/caret.js): the picker's own menu sprang open
  // over the panel at every tap on Aa. Esc and a press outside close the
  // panel wherever the focus is.
  if (show && caretWelcome()) $select('p-substyle').focus();
}
