// @ts-check
// The interactive programme guide: channels as rows, time on the
// horizontal axis.
//
// Both axes are virtualised. 500 channels × 7 days would be hundreds of
// thousands of elements, so only the screenful that is really visible gets
// painted — for the same reason as the list (vlist.js). The grid lines come
// from a background pattern rather than from the DOM, which makes a canvas
// 46,000 pixels wide cost nothing.
//
// The time axis has its zero at midnight: that way the half-hour grid and
// the day boundaries line up with the background pattern without an
// offset.

import { fillName } from './rows.js';
import { clock, shortDay, stampFmt, progressOf } from './format.js';
import { t } from './i18n.js';
import { cssPixels } from './vlist.js';
import { poster } from './poster.js';
import { svg } from './svg.js';

// --epg-row in the CSS, in rem so that it grows with the reader's font
// setting; the pixels are the browser's answer rather than a number here.
let ROW_H = 48;
const ZOOMS = [2, 3, 5, 8];    // pixels per minute

/**
 * What a pinch asks of the zoom: a step in once the fingers are a third
 * further apart than at the last step, a step out once they are a quarter
 * closer, nothing in between (a hand is not still).
 * @param {number} ratio the fingers' distance over what it was
 * @returns {-1 | 0 | 1}
 */
/**
 * The zoom a grid of this width opens at: the widest at which the hour
 * before now fits in the third of the width the present leaves for it,
 * and no wider than the usual one. An upright iPad's 390 px showed 26
 * minutes of the past at the usual zoom, a lying one's 656 px 44.
 * @param {number} view the grid's width in pixels
 * @returns {number} an index of ZOOMS
 */
export function hourZoom(view) {
  let index = 0;
  for (let i = 1; i <= 2; i++) if (LEAD_MIN * ZOOMS[i] <= view / 3) index = i;
  return index;
}

export const pinchStep = (ratio) => (ratio >= 1.33 ? 1 : ratio <= 0.75 ? -1 : 0);
const PAST_DAYS = 2;
const FUTURE_DAYS = 5;
const SLOT_MIN = 30;
const MARGIN_MIN = 90;         // buffer painted outside the visible area
const LEAD_MIN = 60;           // how much of the past shows at the present's position
const TICK_MS = 20e3;

// A day: well inside the 2^31-1 ms a timer takes before it fires at once.
const REMINDER_WAIT_MAX = 24 * 3600e3;

/** How long the reminder timer waits for the first due time: never below zero, never above a day. */
export function reminderDelay(dueMs, now = Date.now()) {
  return Math.min(REMINDER_WAIT_MAX, Math.max(0, dueMs - now));
}

/** Is the programme watchable from the channel's catch-up window? */
export function catchupAvailable(channel, programme, now = Date.now()) {
  if (!channel || !programme || !(Number(channel.archive) > 0)) return false;
  if (!Number.isFinite(programme.start) || !Number.isFinite(programme.stop)
    || programme.stop <= programme.start || programme.start >= now) return false;
  if (channel.cu?.mode === 'vod' && !programme.catchupId) return false;
  return programme.start >= now - channel.archive * 86400e3;
}

export function archiveDays(channels) {
  return channels.reduce((days, ch) => {
    const value = Number(ch.archive);
    return Number.isFinite(value) ? Math.max(days, Math.min(365, Math.ceil(value))) : days;
  }, PAST_DAYS);
}

export class EpgGrid {
  /**
   * @param {object} refs { scroll, canvas, timesInner, chansInner, corner, days, older, clock }
   * @param {object} opts { label, onSelect, onActivate, onChannel, onPlay, onPick, onWindow, reminded }
   */
  constructor(refs, opts = {}) {
    this.el = refs;
    this.epg = null;               // set once the connection is open
    this.channels = [];
    this.pastDays = PAST_DAYS;
    this.playingId = null;
    this.zoomIndex = 2;
    // Set by a step of the viewer's (zoomBy), and by a caller that has a
    // zoom of its own for the window (a phone's guide).
    this.zoomChosen = false;
    this.zoomFixed = false;
    this.origin = 0;
    this.end = 0;
    this.width = 0;
    this.focusTime = Date.now();
    this.cursorRow = 0;
    this.selection = null;         // { row, programme }
    this.open = false;
    this.ticking = false;
    this.timer = null;
    this.lastWindowKey = '';
    this.dayButtons = [];

    this.label = opts.label || ((channel) => channel.n);
    this.onSelect = opts.onSelect || (() => {});
    this.onActivate = opts.onActivate || (() => {});
    this.onChannel = opts.onChannel || (() => {});
    // A channel chosen with the pointer, as against the arrow keys walking
    // past it: the guide plays the first and only shows the second.
    this.onPick = opts.onPick || (() => {});
    this.onPlay = opts.onPlay || (() => {});
    this.onWindow = opts.onWindow || (() => {});
    this.reminded = opts.reminded || (() => false);

    this.nowLine = document.createElement('div');
    this.nowLine.className = 'epg-nowline';
    this.nowHead = document.createElement('div');
    this.nowHead.className = 'epg-nowhead';

    this.el.scroll.addEventListener('scroll', () => this.schedule(), { passive: true });
    // Two fingers drawn apart or together step the zoom, as the bar's +
    // and − do where a pointer has them: under a finger the bar leaves
    // them out (css/narrow.css). The fingers' distance is measured from
    // the last step, so a long pinch takes several.
    let apart = 0;
    const spread = (/** @type {TouchEvent} */ e) => Math.hypot(e.touches[0].clientX - e.touches[1].clientX, e.touches[0].clientY - e.touches[1].clientY);
    this.el.scroll.addEventListener('touchstart', (e) => { apart = e.touches.length === 2 ? spread(e) : 0; }, { passive: true });
    this.el.scroll.addEventListener('touchmove', (e) => {
      if (e.touches.length !== 2 || !apart) return;
      // The two fingers are the zoom's, not a scroll's.
      e.preventDefault();
      const step = pinchStep(spread(e) / apart);
      if (!step) return;
      apart = spread(e);
      const middle = (e.touches[0].clientX + e.touches[1].clientX) / 2 - this.el.scroll.getBoundingClientRect().left;
      this.zoomBy(step, Math.max(0, middle));
    }, { passive: false });
    this.el.scroll.addEventListener('touchend', () => { apart = 0; }, { passive: true });
    this.resizeObserver = new ResizeObserver(() => this.paint());
    this.resizeObserver.observe(this.el.scroll);
    this.el.canvas.addEventListener('click', (e) => this.pick(e, false));
    this.el.canvas.addEventListener('dblclick', (e) => this.pick(e, true));
    // A click on a channel's name chooses the channel, with what is on now;
    // a double click plays it, as the name alone used to.
    this.el.chansInner.addEventListener('click', (e) => {
      const row = e.target.closest('[data-row]');
      if (!row) return;
      this.selectAt(Number(row.dataset.row), Date.now());
      this.onChannel(this.channels[Number(row.dataset.row)]);
      this.onPick(this.channels[Number(row.dataset.row)]);
    });
    this.el.chansInner.addEventListener('dblclick', (e) => {
      const row = e.target.closest('[data-row]');
      if (row) this.onPlay(this.channels[Number(row.dataset.row)]);
    });
  }

  get zoom() { return ZOOMS[this.zoomIndex]; }

  /* -------------------------------------------------------------- time axis */

  minutes(ms) { return (ms - this.origin) / 60000; }
  x(ms) { return this.minutes(ms) * this.zoom; }
  timeAt(px) { return this.origin + (px / this.zoom) * 60000; }

  /**
   * The timeline's dimensions and fixed parts. Does not paint: painting
   * also requests programme data for the visible channels, so it must wait
   * until the scroll is in the right place — otherwise the wrong window's
   * data gets fetched.
   */
  layout() {
    const midnight = new Date().setHours(0, 0, 0, 0);
    this.origin = startOfDay(midnight, -this.pastDays);
    this.end = startOfDay(midnight, FUTURE_DAYS);
    this.width = this.minutes(this.end) * this.zoom;

    this.el.canvas.style.width = `${this.width}px`;
    this.el.timesInner.style.width = `${this.width}px`;
    this.el.canvas.style.setProperty('--slot', `${SLOT_MIN * this.zoom}px`);
    this.el.canvas.style.setProperty('--hour', `${60 * this.zoom}px`);

    this.renderTicks();
    this.renderDays();
  }

  renderTicks() {
    const frag = document.createDocumentFragment();
    const total = this.minutes(this.end);
    for (let m = 0; m < total; m += SLOT_MIN) {
      const at = this.origin + m * 60000;
      const d = new Date(at);
      const midnight = d.getHours() === 0 && d.getMinutes() === 0;
      const tick = document.createElement('div');
      tick.className = 'epg-tick'
        + (d.getMinutes() === 0 ? ' hour' : '')
        + (midnight ? ' day' : '');
      tick.style.left = `${m * this.zoom}px`;
      tick.style.width = `${SLOT_MIN * this.zoom}px`;
      tick.textContent = midnight ? shortDay(at) : clock(at);
      frag.appendChild(tick);
    }
    this.el.timesInner.replaceChildren(frag);
    this.el.timesInner.appendChild(this.nowHead);
  }

  /**
   * Yesterday, today and the days ahead as buttons; the archive's older
   * days in one menu before them, in a place of its own (`older`). With a
   * button for every day the strip began a week back, and today and
   * tomorrow — what the guide is opened for — sat behind a scroll at its
   * far end.
   */
  renderDays() {
    const frag = document.createDocumentFragment();
    this.dayButtons = [];
    const today = new Date().setHours(0, 0, 0, 0), yesterday = startOfDay(today, -1);
    this.earlier = null;
    if (this.origin < yesterday) {
      const select = document.createElement('select');
      select.className = 'epg-day epg-earlier';
      select.setAttribute('aria-label', t('guide.earlier.label'));
      select.append(new Option(t('guide.earlier'), ''));
      for (let at = startOfDay(yesterday, -1); at >= this.origin; at = startOfDay(at, -1)) select.append(new Option(shortDay(at), String(at)));
      select.addEventListener('change', () => { if (select.value) this.goDay(Number(select.value)); });
      this.earlier = { select, before: yesterday };
    }
    this.el.older.replaceChildren(...(this.earlier ? [this.earlier.select] : []));
    for (let at = Math.max(this.origin, yesterday); at < this.end; at = startOfDay(at, 1)) {
      const day = at;
      const button = document.createElement('button');
      button.type = 'button';
      button.className = 'epg-day';
      // Today's is the way back to what is on now (goDay), from another
      // day or another hour of this one: a clock before its name and the
      // now line's colour say so.
      if (day === today) {
        button.classList.add('today');
        button.append(svg('<circle cx="10" cy="10" r="6.5"/><path d="M10 6.2V10l2.7 1.7"/>'), document.createTextNode(shortDay(day)));
      } else button.textContent = shortDay(day);
      button.addEventListener('click', () => this.goDay(day));
      this.dayButtons.push({ at: day, node: button });
      frag.appendChild(button);
    }
    this.el.days.replaceChildren(frag);
  }

  /* ------------------------------------------------------------ painting */

  schedule() {
    if (this.ticking) return;
    this.ticking = true;
    requestAnimationFrame(() => { this.ticking = false; this.paint(); });
  }

  paint() {
    if (!this.open || !this.width) return;
    const { scrollLeft, scrollTop, clientWidth, clientHeight } = this.el.scroll;

    // The header row and the channel column follow the scroll by
    // translating; their own scrollbars would show three overlapping bars.
    this.el.timesInner.style.transform = `translateX(${-scrollLeft}px)`;
    this.el.chansInner.style.transform = `translateY(${-scrollTop}px)`;

    const from = this.timeAt(scrollLeft);
    const to = this.timeAt(scrollLeft + clientWidth);
    const first = Math.max(0, Math.floor(scrollTop / ROW_H) - 2);
    const last = Math.min(this.channels.length, Math.ceil((scrollTop + clientHeight) / ROW_H) + 2);

    this.paintChannels(first, last);
    this.paintBlocks(first, last, scrollLeft, clientWidth);
    this.moveNow();

    this.el.corner.textContent = shortDay(from);
    // The day in view is the day of the moment the present stands at when
    // the grid is at now (scrollToTime's lead), not of the left edge: with
    // the hour before in sight, the first hour of every day marked
    // yesterday.
    const at = this.timeAt(scrollLeft + Math.min(clientWidth / 3, LEAD_MIN * this.zoom));
    for (const day of this.dayButtons) {
      day.node.classList.toggle('active', at >= day.at && at < startOfDay(day.at, 1));
    }
    if (this.earlier) {
      const { select, before } = this.earlier;
      const shown = at < before ? String(startOfDay(new Date(at).setHours(0, 0, 0, 0), 0)) : '';
      if (select.value !== shown && [...select.options].some((o) => o.value === shown)) select.value = shown;
      select.classList.toggle('active', at < before);
    }

    const key = `${first}:${last}:${Math.round(from / 6e5)}:${Math.round(to / 6e5)}`;
    if (key !== this.lastWindowKey) {
      this.lastWindowKey = key;
      this.onWindow(this.channels.slice(first, last), from, to);
    }
  }

  paintChannels(first, last) {
    const frag = document.createDocumentFragment();
    for (let i = first; i < last; i++) {
      const ch = this.channels[i];
      const row = document.createElement('div');
      row.className = 'epg-chan'
        + (String(ch.id) === String(this.playingId) ? ' playing' : '')
        + (i === this.cursorRow ? ' cursor' : '');
      row.dataset.row = String(i);
      row.style.top = `${i * ROW_H}px`;

      row.appendChild(poster('epg-chan-logo', ch.logo, 'channel'));

      const body = document.createElement('div');
      body.className = 'epg-chan-body';
      const name = document.createElement('span');
      name.className = 'epg-chan-name';
      fillName(name, this.label(ch), ch.n);
      body.appendChild(name);
      row.appendChild(body);

      if (ch.archive > 0) {
        const badge = document.createElement('span');
        badge.className = 'epg-chan-rec';
        badge.textContent = t('row.archive', { days: ch.archive });
        badge.title = t('guide.catchup.title', { days: ch.archive });
        row.appendChild(badge);
      }
      frag.appendChild(row);
    }
    this.el.chansInner.replaceChildren(frag);
  }

  paintBlocks(first, last, scrollLeft, clientWidth) {
    const now = Date.now();
    const visFrom = this.timeAt(scrollLeft);
    const visTo = this.timeAt(scrollLeft + clientWidth);
    const margin = MARGIN_MIN * 60000;
    const frag = document.createDocumentFragment();

    for (let i = first; i < last; i++) {
      const ch = this.channels[i];
      const listings = this.epg ? this.epg.listingsIn(ch.id, visFrom - margin, visTo + margin) : null;
      if (!listings) {
        frag.appendChild(this.gap(i, visFrom, visTo, t(ch.epgId ? 'guide.loading' : 'guide.noepg')));
        continue;
      }
      if (!listings.length) {
        frag.appendChild(this.gap(i, visFrom, visTo, t('guide.noepg')));
        continue;
      }
      for (const p of listings) frag.appendChild(this.block(i, ch, p, now, scrollLeft));
    }

    this.el.canvas.replaceChildren(frag);
    this.el.canvas.appendChild(this.nowLine);
  }

  block(row, ch, p, now, scrollLeft) {
    const left = Math.max(0, this.x(p.start));
    const right = Math.min(this.width, this.x(p.stop));
    const width = Math.max(2, right - left - 2);
    const live = p.start <= now && now < p.stop;

    const node = document.createElement('div');
    node.className = 'epg-prog'
      + (live ? ' live' : p.stop <= now ? ' past' : '')
      + (this.isSelected(row, p) ? ' sel' : '')
      + (catchupAvailable(ch, p, now) ? ' rec' : '')
      + (p.start > now && this.reminded(ch, p) ? ' remind' : '');
    node.style.left = `${left}px`;
    node.style.width = `${width}px`;
    node.style.top = `${row * ROW_H + 3}px`;
    node.dataset.row = String(row);
    node.dataset.start = String(p.start);
    node.title = `${clock(p.start)}–${clock(p.stop)}  ${p.title}`;

    const label = document.createElement('div');
    label.className = 'epg-prog-label';
    // A programme running past the edge of the screen: the name and the
    // continuation mark are nudged into view instead of being left behind
    // the scroll. A block entirely outside the edge is not nudged — it is
    // not visible anyway.
    const clip = scrollLeft - left;
    if (clip > 0 && clip < width - 40) {
      node.style.setProperty('--clip', `${clip}px`);
      label.style.paddingLeft = `${clip + 14}px`;
      node.classList.add('clipped');
    }
    label.textContent = p.title || 'Ohjelma';
    node.appendChild(label);

    if (live) {
      const share = progressOf(p, now);
      if (share != null) {
        const fill = document.createElement('i');
        fill.style.width = `${Math.round(share * 100)}%`;
        node.appendChild(fill);
      }
    }
    return node;
  }

  gap(row, from, to, text) {
    const left = Math.max(0, this.x(from));
    const node = document.createElement('div');
    // Not `empty`: that is the empty lists' class, whose padding set these
    // words on the line between two rows and whose width cut the box short.
    node.className = 'epg-prog vacant';
    node.style.left = `${left}px`;
    node.style.width = `${Math.max(2, Math.min(this.width, this.x(to)) - left - 2)}px`;
    node.style.top = `${row * ROW_H + 3}px`;
    node.dataset.row = String(row);
    const label = document.createElement('div');
    label.className = 'epg-prog-label';
    label.textContent = text;
    node.appendChild(label);
    return node;
  }

  moveNow() {
    const now = Date.now();
    const inside = now >= this.origin && now <= this.end;
    this.nowLine.hidden = !inside;
    this.nowHead.hidden = !inside;
    if (this.el.clock) this.el.clock.textContent = stampFmt.format(new Date(now));
    if (!inside) return;
    const x = `${this.x(now)}px`;
    this.nowLine.style.left = x;
    this.nowLine.style.height = `${Math.max(this.channels.length * ROW_H, this.el.scroll.clientHeight)}px`;
    this.nowHead.style.left = x;
  }

  /* -------------------------------------------------------------- selection */

  isSelected(row, p) {
    const sel = this.selection;
    return !!(sel && sel.row === row && sel.programme && sel.programme.start === p.start);
  }

  /**
   * Changes only the highlights. Repainting the whole canvas would pull the
   * elements out from under the mouse mid-click, which would lose the block
   * between a click and a double-click.
   */
  mark() {
    for (const node of this.el.canvas.querySelectorAll('.epg-prog.sel')) node.classList.remove('sel');
    const sel = this.selection;
    if (sel && sel.programme) {
      const hit = this.el.canvas.querySelector(`.epg-prog[data-row="${sel.row}"][data-start="${sel.programme.start}"]`);
      if (hit) hit.classList.add('sel');
    }
    for (const node of this.el.chansInner.children) {
      node.classList.toggle('cursor', Number(node.dataset.row) === this.cursorRow);
    }
  }

  /** Selects the programme on air at the given time on that channel. */
  selectAt(row, time) {
    const ch = this.channels[row];
    if (!ch) return;
    const listings = this.epg ? this.epg.listings(ch.id) : null;
    let programme = null;
    if (listings && listings.length) {
      programme = listings.find((p) => p.start <= time && time < p.stop)
        || listings.reduce((best, p) => (Math.abs(p.start - time) < Math.abs(best.start - time) ? p : best));
    }
    this.cursorRow = row;
    if (programme) this.focusTime = programme.start;
    this.selection = { row, programme };
    this.onSelect(ch, programme);
    this.mark();
  }

  pick(e, activate) {
    const node = e.target.closest('.epg-prog');
    if (!node) return;
    const row = Number(node.dataset.row);
    const ch = this.channels[row];
    if (!ch) return;

    let programme = null;
    if (!node.classList.contains('vacant')) {
      const start = Number(node.dataset.start);
      const listings = (this.epg && this.epg.listings(ch.id)) || [];
      programme = listings.find((p) => p.start === start) || null;
      if (programme) this.focusTime = programme.start;
    }
    this.cursorRow = row;
    this.selection = { row, programme };
    this.onSelect(ch, programme);
    this.mark();
    if (activate) this.onActivate(ch, programme);
    else this.onPick(ch, programme);
  }

  /* ------------------------------------------------------------ movement */

  /**
   * align 'lead' leaves the hour before in view, in a third of the grid's
   * width at the most: what was on just now is what a viewer looks back
   * for, and the programme on air does not start at the screen's edge.
   * It was a quarter of an hour, kept short because a past in view that
   * the short list does not reach makes epg.js fetch the channel's whole
   * programme table; the owner chose the hour, and the tables are kept
   * (js/epg.js).
   */
  scrollToTime(ms, { align = 'left' } = {}) {
    const view = this.el.scroll.clientWidth;
    const lead = align === 'lead' ? Math.min(view / 3, LEAD_MIN * this.zoom) : 0;
    const left = this.x(ms) - lead;
    this.el.scroll.scrollLeft = Math.max(0, Math.min(this.width - view, left));
    this.schedule();
  }

  ensureRowVisible(row) {
    const top = row * ROW_H;
    const { scrollTop, clientHeight } = this.el.scroll;
    if (top < scrollTop) this.el.scroll.scrollTop = top;
    else if (top + ROW_H > scrollTop + clientHeight) this.el.scroll.scrollTop = top + ROW_H - clientHeight;
    this.schedule();
  }

  ensureTimeVisible(programme) {
    const view = this.el.scroll.clientWidth;
    const left = this.el.scroll.scrollLeft;
    const a = this.x(programme.start);
    const b = this.x(programme.stop);
    if (a < left) this.el.scroll.scrollLeft = Math.max(0, a - 40);
    else if (b > left + view) this.el.scroll.scrollLeft = Math.min(this.width - view, Math.max(a - 40, b - view + 40));
    this.schedule();
  }

  goNow() {
    const now = Date.now();
    this.focusTime = now;
    this.scrollToTime(now, { align: 'lead' });
    this.selectAt(this.cursorRow, now);
  }

  /**
   * Scrolls to the start of a day — or to the current time when the day is
   * today. A day boundary is approached without the lead, otherwise
   * "tomorrow" would stop a quarter of an hour inside today.
   */
  goDay(at) {
    const now = Date.now();
    const today = now >= at && now < startOfDay(at, 1);
    const target = today ? now : at;
    this.focusTime = target;
    this.scrollToTime(target, { align: today ? 'lead' : 'left' });
    this.selectAt(this.cursorRow, target);
  }

  nudge(minutes) {
    this.scrollToTime(this.timeAt(this.el.scroll.scrollLeft) + minutes * 60000);
  }

  /**
   * A step in or out. The moment `at` px from the grid's left edge stays
   * where it is: the edge itself for the keys, the place between two
   * fingers for a pinch.
   * @param {number} delta
   * @param {number} [at]
   */
  zoomBy(delta, at = 0) {
    const next = Math.max(0, Math.min(ZOOMS.length - 1, this.zoomIndex + delta));
    if (next === this.zoomIndex) return;
    // The viewer's own zoom from here on: show() leaves it alone.
    this.zoomChosen = true;
    const anchor = this.timeAt(this.el.scroll.scrollLeft + at);
    this.zoomIndex = next;
    this.layout();
    this.scrollToTime(anchor - (at / this.zoom) * 60000);
    this.paint();
  }

  /** Moves the selection to the neighbouring programme on the same channel. */
  step(delta) {
    const ch = this.channels[this.cursorRow];
    const listings = ch && this.epg ? this.epg.listings(ch.id) : null;
    if (!listings || !listings.length) { this.nudge(delta * SLOT_MIN); return; }

    const current = this.selection && this.selection.programme;
    let index = current ? listings.findIndex((p) => p.start === current.start) : -1;
    if (index === -1) index = listings.findIndex((p) => p.start <= this.focusTime && this.focusTime < p.stop);
    const next = listings[index + delta];
    if (!next) { this.nudge(delta * SLOT_MIN); return; }

    this.focusTime = next.start;
    this.selection = { row: this.cursorRow, programme: next };
    this.ensureTimeVisible(next);
    this.onSelect(ch, next);
    this.mark();
  }

  moveRow(delta) {
    if (!this.channels.length) return;
    const row = Math.max(0, Math.min(this.channels.length - 1, this.cursorRow + delta));
    this.ensureRowVisible(row);
    this.selectAt(row, this.focusTime);
  }

  activate() {
    const ch = this.channels[this.cursorRow];
    if (ch) this.onActivate(ch, this.selection ? this.selection.programme : null);
  }

  /** @returns {boolean} whether the key was handled */
  handleKey(e) {
    switch (e.key) {
      case 'ArrowDown': this.moveRow(1); return true;
      case 'ArrowUp': this.moveRow(-1); return true;
      case 'PageDown': this.moveRow(this.rowsPerScreen()); return true;
      case 'PageUp': this.moveRow(-this.rowsPerScreen()); return true;
      case 'ArrowRight': this.step(1); return true;
      case 'ArrowLeft': this.step(-1); return true;
      case 'Home': this.goNow(); return true;
      case 'Enter': this.activate(); return true;
      case '+': this.zoomBy(1); return true;
      case '-': this.zoomBy(-1); return true;
      default: return false;
    }
  }

  rowsPerScreen() { return Math.max(1, Math.floor(this.el.scroll.clientHeight / ROW_H) - 1); }

  /* ---------------------------------------------------------------- state */

  /**
   * The channels the grid shows. The list repaints for many reasons that
   * leave its channels as they were — a favourite starred, the language
   * switched, the catalogue refreshed in the background — and each repaint
   * hands its rows here. A new set starts at the top; the same set keeps
   * the row chosen, by its channel rather than its number, and the scroll,
   * which used to go back to the first channel every time.
   */
  setChannels(items) {
    const anchor = this.width ? this.timeAt(this.el.scroll.scrollLeft) : Date.now();
    const same = sameChannels(this.channels, items);
    const chosen = same ? this.channels[this.cursorRow] : null;
    this.channels = items;
    const days = archiveDays(items);
    if (days !== this.pastDays) {
      this.pastDays = days;
      if (this.open) { this.layout(); this.scrollToTime(anchor); }
    }
    this.lastWindowKey = '';
    const height = `${Math.max(1, items.length) * ROW_H}px`;
    this.el.canvas.style.height = height;
    this.el.chansInner.style.height = height;
    if (same) {
      const row = chosen ? items.findIndex((c) => String(c.id) === String(chosen.id)) : -1;
      this.cursorRow = Math.max(0, row);
      if (this.selection) this.selection = { ...this.selection, row: this.cursorRow };
    } else {
      this.cursorRow = 0;
      this.selection = null;
      this.el.scroll.scrollTop = 0;
    }
    this.paint();
  }

  /**
   * The time axis, the day buttons and the Earlier menu written again, for
   * a change of language: they are written only when the guide opens, the
   * zoom changes or the day turns, and stayed in the language they were
   * written in. The scroll and the selection stay where they are.
   */
  relayout() {
    if (!this.open) return;
    this.layout();
    this.paint();
    const sel = this.selection;
    if (sel && this.channels[sel.row]) this.onSelect(this.channels[sel.row], sel.programme);
  }

  setPlaying(streamId) {
    this.playingId = streamId == null ? null : String(streamId);
    if (this.open) this.schedule();
  }

  focusChannel(streamId) {
    const row = this.channels.findIndex((c) => String(c.id) === String(streamId));
    if (row < 0) return false;
    this.ensureRowVisible(row);
    this.selectAt(row, this.focusTime);
    return true;
  }

  /** Programme data arrived: the selection is completed if it was left empty. */
  invalidate() {
    if (!this.open) return;
    if (this.selection && !this.selection.programme) this.selectAt(this.selection.row, this.focusTime);
    this.schedule();
  }

  show() {
    this.open = true;
    // The reader's font setting may have moved since the guide was last open.
    ROW_H = cssPixels('--epg-row', ROW_H);
    if (!this.zoomChosen && !this.zoomFixed) this.zoomIndex = hourZoom(this.el.scroll.clientWidth);
    this.layout();
    this.goNow();
    this.paint();
    if (!this.timer) this.timer = setInterval(() => this.tick(), TICK_MS);
  }

  hide() {
    this.open = false;
    clearInterval(this.timer);
    this.timer = null;
  }

  /** The clock runs, so the "now" line and the programmes on air go stale. */
  tick() {
    // The guide can be open when the day turns over, at which point the
    // timeline's zero and the day names ("today") point at yesterday.
    if (startOfDay(Date.now()) !== startOfDay(this.origin, this.pastDays)) {
      const anchor = this.timeAt(this.el.scroll.scrollLeft);
      this.layout();
      this.scrollToTime(anchor);
    }
    this.paint();
  }
}

/**
 * Whether two lists hold the same channels, in whatever order: a new sort
 * order is the same set, a group switched or a search typed is another.
 */
export function sameChannels(a, b) {
  if (!a || !b || a.length !== b.length || !a.length) return false;
  const ids = new Set(a.map((c) => String(c.id)));
  return b.every((c) => ids.has(String(c.id)));
}

/** The start of the day n days from now. Under daylight saving a day is
 *  not 24 h. */
function startOfDay(ms, offsetDays = 0) {
  const d = new Date(ms);
  d.setHours(0, 0, 0, 0);
  d.setDate(d.getDate() + offsetDays);
  return d.getTime();
}
