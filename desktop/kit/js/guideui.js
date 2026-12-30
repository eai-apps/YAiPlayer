// @ts-check
// The programme guide in the player: opening and closing it over the list,
// its column with the channel's programmes and the small picture, the
// programme search, and the guide's favourites switch. The grid itself is
// js/epggrid.js.
//
// Moved out of app.js. It takes the player's state, and the parts app.js
// builds, from js/state.js.

import { fillName } from './rows.js';
import { EpgGrid, catchupAvailable } from './epggrid.js';
import { ProgrammeSearch } from './programmesearch.js';
import { clock, duration } from './format.js';
import { freshItem, listName } from './coversui.js';
import { playCatchup, recordingOf, recordingOn, toggleProgrammeRecording } from './recordingsui.js';
import { poster } from './poster.js';
import { reminderKey, reminders, toggleReminder } from './remindersui.js';
import { renderInfoStrip } from './infostrip.js';
import { t } from './i18n.js';
import * as store from './config.js';
import { activateTab, catalogueSearch, goToChannel, searchLimit, state, updateAddress, visibleGroups, visibleRows, vlist } from './state.js';
import { emptyState } from './rows.js';
import { openSetup } from './setupui.js';
import { playItem } from './playing.js';
import { toast } from './toast.js';
import { $, el, $select } from './dom.js';
import { sideScroll } from './sidescroll.js';

// A phone's guide (css/last.css): a tap on a programme opens its panel as a
// sheet rather than starting the channel, which there would play unseen
// under the guide; the zoom is one, about an hour and a half across.
const PHONE = '(max-width: 600px)';
const phone = () => matchMedia(PHONE).matches;
const PHONE_ZOOM = 1;
function openSheet() {
  el.main.classList.add('guide-sheet');
  // The search's field would keep the keyboard up over the sheet, which
  // stands at the window's foot: under a finger the field gives it up.
  const field = document.activeElement;
  if (field instanceof HTMLElement && field.matches('input') && matchMedia('(hover: none)').matches) field.blur();
}
export function closeSheet() { el.main.classList.remove('guide-sheet'); }

export const grid = new EpgGrid({
  scroll: $('epg-scroll'), canvas: $('epg-canvas'),
  timesInner: $('epg-times-inner'), chansInner: $('epg-chans-inner'),
  corner: $('epg-corner'), days: $('epg-days'), older: $('epg-older'), clock: $('epg-clock'),
}, {
  // Each channel by its own group's rules: the guide's favourites and its
  // all-channels search hold other countries than the list beside them.
  label: listName,
  onSelect: renderGuidePreview,
  onActivate: activateProgramme,
  onChannel: (channel) => channel && showGuideChannel(channel),
  onPlay: (channel) => channel && playChannel(channel),
  onPick: (channel, programme) => channel && (phone() ? openSheet() : pickProgramme(channel, programme)),
  onWindow: (items, from, to) => state.epg && state.epg.setVisibleWindow(items, from, to),
  reminded: (channel, programme) => reminders.has(reminderKey(channel, programme)),
});
// The days scroll sideways where the bar is narrow.
sideScroll($('epg-days'), { compact: true, className: 'epg-days-scroll', follow: '.epg-day.active' });

export let guideOpen = false;

export const programmeSearch = new ProgrammeSearch({
  getEpg: () => state.epg,
  // Each channel by its own group's rules: the guide's favourites and its
  // all-channels search hold other countries than the list beside them.
  label: listName,
  getChannels: async (scope, signal, { everyGroup = false } = {}) => {
    if (scope === 'all') {
      const library = state.lib;
      const channels = await library.ensureFull('live', { signal });
      if (signal.aborted || library !== state.lib) throw new DOMException('Cancelled', 'AbortError');
      return visibleRows(channels, { everyGroup });
    }
    return guideChannels();
  },
  limit: () => searchLimit('live'),
  onLeave: () => focusGrid(),
  // On a phone the panel is the sheet, closed until asked for: a result
  // that is not on now only filled it, and the tap showed nothing (a
  // double click, which a finger does not make, was the other way in).
  onSelect: (channel, programme) => { renderGuidePreview(channel, programme); if (phone()) openSheet(); },
  onActivate: activateProgramme,
  onPick: (channel, programme) => (phone() ? openSheet() : pickProgramme(channel, programme)),
  onMode: (searching) => {
    $('epg-body').hidden = searching;
    if (!searching) showProgrammeSearch(false);
    if (searching) grid.hide();
    else if (guideOpen && !grid.open) grid.show();
  },
});

export async function toggleGuide() {
  if (guideOpen) closeGuide(); else await openGuide();
}

export async function openGuide() {
  if (guideOpen) return;
  if (!state.lib || !state.epg) {
    toast(t('guide.needserver'), { kind: 'warn', action: { label: t('btn.settings'), onClick: openSetup } });
    return;
  }
  if (!state.epg.enabled) {
    toast(t('guide.epgoff'), { kind: 'warn', action: { label: t('guide.epgon'), onClick: switchEpgOn } });
    return;
  }
  // The guide shows channel rows, so it needs the channel tab's contents.
  if (state.tab !== 'live' || state.detail) await activateTab('live', { restore: true });

  // The favourites stay chosen with none starred: the guide says so in
  // their place, as "Filter countries" does, rather than turning the
  // switch off behind the viewer's back.
  const channels = guideChannels();
  if (!channels.length && !guideFavorites) { toast(t('guide.needgroup'), { kind: 'warn' }); return; }

  guideOpen = true;
  el.main.classList.add('guide');
  el.epg.hidden = false;
  el.epgPreview.hidden = false;
  $('btn-guide').setAttribute('aria-expanded', 'true');

  renderGuideGroups();
  renderGuideFavorites();
  grid.epg = state.epg;
  grid.setPlaying(state.playing && state.playing.k === 0 ? state.playing.id : null);
  setGridChannels(channels);
  grid.zoomFixed = phone();
  if (phone() && !grid.zoomChosen) grid.zoomIndex = PHONE_ZOOM;
  grid.show();
  if (state.playing && state.playing.k === 0) grid.focusChannel(state.playing.id);
  focusGrid();
  updateAddress();
}

/** The switch the "programme data is off" message offers, and the guide after it. */
async function switchEpgOn() {
  state.settings = await store.saveSettings({ epgEnabled: true });
  if (state.epg) state.epg.enabled = true;
  await openGuide();
}

export function closeGuide() {
  if (!guideOpen) return;
  const restoreFocus = el.epg.contains(document.activeElement) || el.epgPreview.contains(document.activeElement)
    || document.activeElement === $('epg-close');
  guideOpen = false;
  closeSheet();
  showProgrammeSearch(false);
  programmeSearch.clear();
  grid.hide();
  el.main.classList.remove('guide');
  el.epg.hidden = true;
  el.epgPreview.hidden = true;
  $('btn-guide').setAttribute('aria-expanded', 'false');
  if (restoreFocus) $('btn-guide').focus();
  vlist.refresh();
  renderInfoStrip();
  updateAddress();
}

/** The phone's programme search, shown behind its mark or put away. */
function showProgrammeSearch(on) {
  el.epg.classList.toggle('searching', on);
  $('epg-search').setAttribute('aria-expanded', String(on));
  if (on) $('programme-query').focus();
}

/**
 * The phone's controls: the search's mark, and the sheet's close button,
 * swipe and Escape (before the guide's own Escape, which would close it).
 */
export function wirePhoneGuide() {
  $('epg-search').addEventListener('click', () => showProgrammeSearch(!el.epg.classList.contains('searching')));
  $('epgv-close').addEventListener('click', closeSheet);
  let startY = null;
  el.epgPreview.addEventListener('pointerdown', (e) => { startY = e.clientY; });
  el.epgPreview.addEventListener('pointerup', (e) => {
    if (startY != null && e.clientY - startY > 60 && el.epgPreview.scrollTop <= 0) closeSheet();
    startY = null;
  });
  document.addEventListener('keydown', (e) => {
    if (e.key === 'Escape' && el.main.classList.contains('guide-sheet')) {
      e.stopImmediatePropagation();
      e.preventDefault();
      closeSheet();
      focusGrid();
    }
  }, true);
  // Turned wider than a phone, the sheet is the side panel again.
  matchMedia(PHONE).addEventListener('change', (e) => { if (!e.matches) closeSheet(); });
}

/** A group selector for the guide: the sidebar is hidden in guide mode. */

/* The guide's favourites. */

// The guide narrowed to the favourite channels, from every group at once,
// in the order they were starred. A choice of this browser's that stays
// from one opening of the guide to the next (ui.guideFavorites), also
// while no channel is starred; the list beside the guide keeps the group
// it shows. Not tied to "Filter countries": the two answer different
// questions, the countries a viewer watches and the channels they follow.
export let guideFavorites = false;
/** The guide's favourites switch as stored, at start-up. */
export function restoreGuideFavorites(on) { guideFavorites = Boolean(on); }

/** The favourite channels, as the library holds them now when it does. */
function favoriteChannels() {
  return [...state.favorites.values()].filter((f) => f.k === 0).map((f) => freshItem(f) || f);
}

/** The guide's channels: the favourites, or the list's own. */
function guideChannels() {
  return guideFavorites ? favoriteChannels() : state.rows.filter((it) => it.k === 0);
}

/**
 * The switch stands beside the search field, and in the bar, before the
 * search's mark, where the field waits behind that mark and would take
 * the switch out of sight with it: the layouts of css/last.css (a phone)
 * and css/narrow.css (a low window).
 */
const searchFolded = matchMedia('(max-width: 600px), (max-height: 440px) and (min-width: 601px)');
function placeGuideFavorites() {
  if (searchFolded.matches) $('epg-search').before($('epg-favs'));
  else $('programme-form').append($('epg-favs'));
}
searchFolded.addEventListener('change', placeGuideFavorites);
placeGuideFavorites();

function renderGuideFavorites() {
  const button = $('epg-favs');
  button.setAttribute('aria-pressed', String(guideFavorites));
  // A group means nothing while the favourites are shown.
  $select('epg-group').disabled = guideFavorites;
}

/**
 * What stands in place of a grid with no channel: for the favourites the
 * line that says why it is empty and what to do, in the words "Filter
 * countries" uses for its own favourites (a toast said it once, and the
 * switch went off by itself); for a search that left no channel the
 * list's own words with its way out, and for an empty list the list's.
 * The grid was a blank sheet under its days.
 */
function gridHint() {
  if (guideFavorites) return t('guide.favs.nofavs');
  if (!state.query) return emptyState(t('empty.plain'), t('empty.plain.text'));
  return emptyState(t('empty.nohits'), t('empty.nohits.text', { query: state.query }),
    { label: t('search.clear'), onClick: () => { catalogueSearch.clear(); focusGrid(); } }, 'search');
}

/** The grid's channels, or what says why there are none. */
export function setGridChannels(channels) {
  const none = !channels.length;
  const wasNone = el.epg.classList.contains('no-channels');
  $('epg-hint').hidden = !none;
  $('epg-hint').replaceChildren(...(none ? [gridHint()] : []));
  // The grid, its days and its arrows go while it has no row to show:
  // with nothing to measure, the days strip named a day long past.
  el.epg.classList.toggle('no-channels', none);
  grid.setChannels(channels);
  // Back from none, the grid is measured again and starts at the present.
  if (wasNone && !none && grid.open) grid.goNow();
}

export async function setGuideFavorites(on) {
  guideFavorites = on;
  renderGuideFavorites();
  store.saveUiState({ guideFavorites: on });
  if (!guideOpen) return;
  setGridChannels(guideChannels());
  if (state.playing && state.playing.k === 0) grid.focusChannel(state.playing.id);
}

/** A star given or taken while the guide shows the favourites: the guide follows. */
export function favoritesChanged() {
  if (!guideOpen || !guideFavorites) return;
  setGridChannels(favoriteChannels());
}

export function renderGuideGroups() {
  const select = $select('epg-group');
  const frag = document.createDocumentFragment();
  const all = document.createElement('option');
  all.value = '';
  all.textContent = t('guide.allchannels');
  frag.appendChild(all);
  for (const group of visibleGroups('live')) {
    const option = document.createElement('option');
    option.value = group.name;
    option.textContent = state.lib.label('live', group.name);
    frag.appendChild(option);
  }
  select.replaceChildren(frag);
  select.value = state.group ?? '';
  // Called again on a change of language, which the line about no
  // favourites follows too.
  if (!$('epg-hint').hidden) $('epg-hint').replaceChildren(gridHint());
}

// The channel whose name was clicked in the guide: its panel lists what
// comes after the programme on now. Any other choice in the grid — a
// programme, an arrow key — is about one programme, and the list goes.
export let guideChannel = null;
const UPCOMING = 10;

export function showGuideChannel(channel) {
  guideChannel = String(channel.id);
  // The guide's own window is some twelve hours of programmes, which is
  // the ten that come next on all but the shortest of slots.
  state.epg?.want(channel, { priority: true, mode: 'grid' });
  renderGuidePreview(channel, state.epg?.nowNext(channel.id)?.now || null, { upcoming: true });
}

/** The programmes after the one shown, times and titles only. */
function renderUpcoming(channel, programme) {
  const list = $('epgv-next');
  const now = Date.now();
  const after = programme ? programme.stop : now;
  const items = (state.epg?.listings(channel.id) || []).filter((p) => p.start >= after).slice(0, UPCOMING);
  list.replaceChildren(...items.map((p) => {
    const li = document.createElement('li');
    const time = document.createElement('span');
    time.className = 'epgv-next-time';
    time.textContent = `${clock(p.start)}–${clock(p.stop)}`;
    const title = document.createElement('span');
    title.className = 'epgv-next-title';
    title.textContent = p.title;
    li.append(time, title);
    return li;
  }));
  list.hidden = !items.length;
}

// What the panel shows, for painting it again when a recording changes.
let guidePreview = null;

export function refreshGuidePreview() {
  if (guideOpen && guidePreview) renderGuidePreview(guidePreview.channel, guidePreview.programme, { upcoming: guidePreview.upcoming });
}

export function renderGuidePreview(channel, programme, { upcoming = false } = {}) {
  if (!channel) return;
  guidePreview = { channel, programme, upcoming };
  if (!upcoming) guideChannel = null;
  if (upcoming) renderUpcoming(channel, programme);
  else $('epgv-next').hidden = true;
  const logo = poster('epgv-logo', channel.logo, 'channel');
  logo.id = 'epgv-logo';
  $('epgv-logo').replaceWith(logo);

  fillName($('epgv-name'), listName(channel), channel.n);

  const now = Date.now();
  const meta = [];
  if (channel.archive > 0) meta.push(t('guide.catchup', { days: channel.archive }));
  if (state.lib && channel.cats && channel.cats.length) meta.push(state.lib.categoryLabel('live', channel.cats[0]));
  if (programme) {
    const minutes = Math.round((programme.stop - programme.start) / 60000);
    if (minutes > 0) meta.push(duration(minutes * 60));
    if (programme.stop <= now) meta.push(t('guide.ended'));
    else if (programme.start > now) meta.push(t('guide.startsin', { when: relativeSoon(programme.start, now) }));
  }
  $('epgv-meta').textContent = meta.join(', ');

  const slot = $('epgv-slot');
  slot.replaceChildren();
  if (programme) {
    slot.appendChild(document.createTextNode(`${clock(programme.start)}–${clock(programme.stop)}`));
    const title = document.createElement('b');
    title.textContent = programme.title;
    slot.appendChild(title);
  }

  $('epgv-desc').textContent = programme
    ? (programme.description || '')
    : t('guide.noepg.channel');

  // Said out loud when the cursor moves: the channel, and the programme it
  // has landed on. The panel above shows more, but a description read on
  // every arrow press would bury the one thing that changed.
  $('epg-announce').textContent = [
    $('epgv-name').textContent,
    programme ? `${clock(programme.start)}–${clock(programme.stop)}` : null,
    programme ? programme.title : t('guide.noepg.channel'),
  ].filter(Boolean).join(', ');

  const actions = $('epgv-actions');
  // The channel is playing already, in the corner, since it was chosen;
  // the way on is to its own list, where the big player has it.
  /** @type {{ label: string, primary?: boolean, onClick: () => any }[]} */
  const buttons = [{ label: t('guide.gotochannel'), primary: true, onClick: () => goToChannel(channel) }];
  if (catchupAvailable(channel, programme, now)) {
    buttons.unshift({ label: t(programme.stop > now ? 'guide.startover' : 'guide.watch.recording'), primary: true, onClick: () => playCatchup(channel, programme) });
    buttons[1].primary = false;
  }
  if (programme && programme.start > now) {
    const set = reminders.has(reminderKey(channel, programme));
    buttons.push({ label: t(set ? 'guide.remind.cancel' : 'guide.remind'), onClick: () => toggleReminder(channel, programme) });
  }
  if (programme && programme.stop > now && recordingOn()) {
    const planned = recordingOf(channel, programme);
    const label = !planned ? 'rec.record' : planned.state === 'recording' ? 'rec.stop' : 'rec.cancel';
    buttons.push({ label: t(label), onClick: () => toggleProgrammeRecording(channel, programme) });
  }
  actions.replaceChildren(...buttons.map(({ label, primary, onClick }) => {
    const button = document.createElement('button');
    button.type = 'button';
    button.className = primary ? 'primary' : 'ghost';
    button.textContent = label;
    button.addEventListener('click', onClick);
    return button;
  }));
}

/** Enter, or a double-click in the grid. */
function activateProgramme(channel, programme) {
  if (!channel) return;
  const now = Date.now();
  if (programme && programme.stop <= now) {
    if (catchupAvailable(channel, programme, now)) playCatchup(channel, programme);
    else toast(t('guide.norecording'), { kind: 'warn' });
    return;
  }
  if (programme && programme.start > now) {
    const action = reminders.has(reminderKey(channel, programme)) ? null
      : { label: t('guide.remind'), onClick: () => toggleReminder(channel, programme) };
    toast(t('guide.starts', { title: programme.title, time: clock(programme.start) }), { action });
    return;
  }
  playChannel(channel);
}

/**
 * A click on a programme, in the grid as in the search results: one on now
 * (or a channel's name, or a gap without programme data) plays the channel
 * at once; one that has ended or is still to come is only chosen, and the
 * preview beside offers its catch-up or a reminder. The grid used to start
 * the channel live for any of them, which the search had stopped doing.
 */
function pickProgramme(channel, programme) {
  const now = Date.now();
  if (programme && (programme.stop <= now || programme.start > now)) return;
  playChannel(channel);
}

/**
 * A channel chosen in the guide or its search, playing at once in the
 * guide's corner — unless it already is, live or from its archive: a
 * second click on the same channel, to read about another of its
 * programmes, does not start it over.
 */
function playChannel(channel) {
  const id = String(channel.id);
  if (state.playing?.k === 0 && String(state.playing.id) === id) return;
  if (state.catchup && String(state.catchup.channel?.id) === id) return;
  playItem(channel);
}

/** Keyboard control belongs to the grid, not to the last button pressed. */
export function focusGrid() {
  $('epg-scroll').focus({ preventScroll: true });
}

function relativeSoon(start, now) {
  const minutes = Math.round((start - now) / 60000);
  if (minutes < 60) return t('guide.minutes', { minutes });
  return t('guide.at', { time: clock(start) });
}
