// @ts-check
// The two dialogs a viewer arranges the channels with: the countries they
// watch, and what they have hidden.
//
// They replace the channel editor, a dialog that did everything — every
// channel and every category, hidden or shown, dragged into an order of
// its own — and was hard to use for anything. What a viewer actually does
// is narrower: keep the few countries they watch, put a few channels at
// the top (the ⋯ on a row, see js/rowmenu.js), hide one now and then, and
// once in a while take something back. Each of those is now one gesture.

import { t, localeTag } from './i18n.js';
import { nf } from './format.js';
import { wireModal } from './modal.js';
import { searchKey, searchTerms, matchesTerms } from './name.js';
import { poster } from './poster.js';
import { caretWelcome } from './caret.js';
import { emptyState } from './rows.js';

/** @param {string} id */
const $ = (id) => document.getElementById(id);
/** @param {string} id */
const $input = (id) => /** @type {HTMLInputElement} */ ($(id));
/** @param {string} id */
const $dialog = (id) => /** @type {HTMLDialogElement} */ ($(id));
/** @param {string} id */
const $button = (id) => /** @type {HTMLButtonElement} */ ($(id));
/** A list's rows, which are elements of the page and nothing less. @param {string} id @returns {HTMLElement[]} */
const rowsOf = (id) => /** @type {HTMLElement[]} */ ([...$(id).children]);

/**
 * "Which countries do you watch?" Every live group with a box; what is left
 * unticked is left out of the lists, the search and the guide. Nothing
 * ticked is the same as everything: the setting then filters nothing.
 */
export class CountryPicker {
  constructor(onSave) {
    this.dialog = $dialog('countries');
    this.onSave = onSave;
    this.chosen = new Set();
    wireModal(this.dialog, () => this.dialog.close());
    $('countries-cancel').addEventListener('click', () => this.dialog.close());
    $('countries-filter').addEventListener('input', () => this.filter());
    for (const radio of this.modes()) {
      radio.addEventListener('change', () => { if (radio.checked) this.setMode(radio.value); });
    }
    $('countries-toggle').addEventListener('change', () => {
      // Read before the mode changes: choosing the mode sets the box from
      // the rows, none of them ticked yet, and the first click was undone.
      const tick = $input('countries-toggle').checked;
      if (this.mode !== 'chosen') this.setMode('chosen');
      for (const row of rowsOf('countries-list')) {
        if (row.hidden) continue;
        const box = row.querySelector('input');
        box.checked = tick;
        const name = row.dataset.name;
        if (tick) this.chosen.add(name); else this.chosen.delete(name);
      }
      this.status();
    });
    $('countries-save').addEventListener('click', async () => {
      const button = $button('countries-save');
      button.disabled = true;
      try {
        // Every country ticked is the same as none: all of them, and a
        // country the provider adds later shows too. The list is kept
        // whatever the mode, so that choosing it again brings it back.
        const every = this.chosen.size >= this.groups.length;
        const mode = this.mode === 'chosen' && (every || !this.chosen.size) ? 'all' : this.mode;
        await (this.save || this.onSave)({ mode, chosen: every ? [] : [...this.chosen] });
        this.dialog.close();
      } catch {
        $('countries-status').textContent = t('organize.savefailed');
      } finally { button.disabled = false; }
    });
  }

  /** The three ways to choose, as their radio buttons. @returns {NodeListOf<HTMLInputElement>} */
  modes() { return this.dialog.querySelectorAll('input[name="countries-mode"]'); }

  /**
   * @param {object} asked
   * @param {{ name: string }[]} asked.groups the live groups
   * @param {Map<string, number> | null} asked.counts channels per group, when known
   * @param {string[]} asked.chosen the groups chosen now
   * @param {string} [asked.mode]
   * @param {string[]} [asked.favorites]
   * @param {string[]} [asked.suggested] groups to offer first: the browser's country
   *        or countries, ticked as an offer while nothing has been chosen
   * @param {((choice: { mode: string, chosen: string[] }) => any) | null} [asked.onSave]
   * @param {Record<string, string> | null} [asked.texts]
   * @param {(name: string) => string} [asked.label]
   */
  show({ groups, counts, chosen, mode = 'chosen', favorites = [], suggested = [], onSave = null, texts = null, label = (name) => name }) {
    // What a group is shown as (a country in the viewer's language); it
    // is chosen and kept by its own name.
    this.label = label;
    // The same dialog chooses the films' and the series' categories: their
    // own words and their own place to save, the countries' otherwise.
    this.save = onSave;
    this.texts = { title: 'categories.title', help: 'categories.help', filter: 'categories.filter', all: 'categories.all', words: 'categories', ...texts };
    for (const value of ['all', 'favorites', 'chosen']) $(`countries-mode-${value}`).textContent = t(`${this.texts.words}.mode.${value}`);
    this.favorites = favorites.filter((name) => groups.some((g) => g.name === name));
    $('countries-title').textContent = t(this.texts.title);
    this.dialog.querySelector('.editor-help').textContent = t(this.texts.help);
    $input('countries-filter').placeholder = t(this.texts.filter);
    $('countries-filter').setAttribute('aria-label', t(this.texts.filter));
    this.groups = groups;
    this.counts = counts;
    this.suggested = new Set(suggested.filter((name) => groups.some((g) => g.name === name)));
    this.chosen = new Set(chosen.length ? chosen : this.suggested);
    $input('countries-filter').value = '';
    $('countries-status').textContent = '';
    this.render();
    this.reserveStatus();
    this.setMode(mode);
    this.dialog.showModal();
    if (caretWelcome()) $('countries-filter').focus();
  }

  render() {
    const collate = new Intl.Collator(localeTag()).compare;
    const ordered = [...this.groups].sort((a, b) =>
      Number(this.suggested.has(b.name)) - Number(this.suggested.has(a.name)) || collate(this.label(a.name), this.label(b.name)));
    const list = $('countries-list');
    list.replaceChildren(...ordered.map((group) => {
      const row = document.createElement('label');
      row.className = 'choice-row';
      row.dataset.key = searchKey(`${this.label(group.name)} ${group.name}`);
      row.dataset.name = group.name;
      const box = document.createElement('input');
      box.type = 'checkbox';
      box.checked = this.chosen.has(group.name);
      box.addEventListener('change', () => {
        // A tick is a choice of its own: the list's mode comes with it.
        if (this.mode !== 'chosen') this.setMode('chosen');
        if (box.checked) this.chosen.add(group.name); else this.chosen.delete(group.name);
        this.status();
      });
      const name = document.createElement('span');
      name.className = 'choice-name';
      name.textContent = this.label(group.name);
      row.append(box, name);
      if (this.suggested.has(group.name)) {
        const tag = document.createElement('span');
        tag.className = 'choice-tag';
        tag.textContent = t('countries.suggested');
        row.append(tag);
      }
      const count = this.counts?.get(group.name);
      if (count != null) {
        const n = document.createElement('span');
        n.className = 'choice-count';
        n.textContent = nf.format(count);
        row.append(n);
      }
      return row;
    }));
    this.filter();
  }

  /**
   * The mode chosen above the list. The list answers only "chosen" and is
   * dimmed otherwise, but stays in reach: a tick in it chooses that mode.
   */
  setMode(mode) {
    this.mode = ['all', 'favorites', 'chosen'].includes(mode) ? mode : 'all';
    for (const radio of this.modes()) radio.checked = radio.value === this.mode;
    this.dialog.classList.toggle('choosing', this.mode === 'chosen');
    this.status();
  }

  filter() {
    const terms = searchTerms($input('countries-filter').value);
    let shown = 0;
    for (const row of rowsOf('countries-list')) {
      row.hidden = terms.length > 0 && !matchesTerms(row.dataset.key, terms);
      if (!row.hidden) shown++;
    }
    // A filter that leaves no country says so, where the list was.
    const none = terms.length > 0 && !shown;
    $('countries-list').classList.toggle('none', none);
    $('countries-empty').hidden = !none;
    // "Select all shown" over no rows at all offered a box that did nothing.
    $('countries-all-row').hidden = none;
    $('countries-empty').replaceChildren(...(none ? [emptyState(t('empty.nohits'), t('empty.nohits.text', { query: $input('countries-filter').value.trim() }), null, 'search')] : []));
    $('countries-toggle-label').textContent = t(terms.length ? 'countries.toggle.shown' : 'countries.toggle');
    this.status();
  }

  /** "3 of 40 chosen" for a count of them. */
  chosenText(count) {
    return t('countries.chosen', { count, n: nf.format(count), total: nf.format(this.groups.length) });
  }

  /**
   * The favourite ones, or what to do when there are none yet: the status
   * of the second mode, which stays the same while the dialog is open.
   */
  favoritesText() {
    return this.favorites.length ? this.chosenText(this.favorites.length) : t(`${this.texts.words}.mode.nofavs`);
  }

  /**
   * Every text the status can take while the dialog is open, laid unseen
   * in its cell: the row takes the height of the longest at whatever width
   * and in whatever language, and keeps it whichever mode is chosen. The
   * chosen count at its widest is the whole list's.
   */
  reserveStatus() {
    $('countries-status-room').replaceChildren(...[t(this.texts.all), this.favoritesText(),
      this.chosenText(this.groups.length), t('organize.savefailed')].map((text) => {
      const line = document.createElement('span');
      line.textContent = text;
      return line;
    }));
  }

  status() {
    if (this.mode === 'all') { $('countries-status').textContent = t(this.texts.all); return; }
    if (this.mode === 'favorites') { $('countries-status').textContent = this.favoritesText(); return; }
    $('countries-status').textContent = this.chosen.size ? this.chosenText(this.chosen.size) : t(this.texts.all);
    // The box over the list says what the rows it reaches hold: all of
    // them ticked, none, or some (the dash).
    const shown = rowsOf('countries-list').filter((row) => !row.hidden);
    const ticked = shown.filter((row) => this.chosen.has(row.dataset.name)).length;
    const toggle = $input('countries-toggle');
    toggle.disabled = !shown.length;
    toggle.checked = shown.length > 0 && ticked === shown.length;
    toggle.indeterminate = ticked > 0 && ticked < shown.length;
  }
}

/**
 * What has been hidden, each with Show again. Channels hidden from a row's
 * menu, and the categories the channel editor used to hide.
 */
export class HiddenList {
  constructor(onChange) {
    this.dialog = $dialog('hidden');
    this.onChange = onChange;
    wireModal(this.dialog, () => this.dialog.close());
    $('hidden-close').addEventListener('click', () => this.dialog.close());
    $('hidden-all').addEventListener('click', async () => {
      await this.onChange({ hiddenChannels: [], hiddenCategories: [] });
      this.dialog.close();
    });
  }

  /**
   * @param {object} prefs the channel preferences
   * @param {(id: string) => object | null} channel a hidden channel by id, when the list knows it
   * @param {(id: string) => string} categoryName
   */
  show(prefs, channel, categoryName) {
    this.prefs = prefs;
    this.channel = channel;
    this.categoryName = categoryName;
    this.render();
    if (!this.dialog.open) this.dialog.showModal();
  }

  render() {
    const { hiddenChannels, hiddenCategories } = this.prefs;
    const rows = [
      ...hiddenChannels.map((id) => ({ kind: 'channel', id, item: this.channel(id) })),
      ...hiddenCategories.map((id) => ({ kind: 'category', id })),
    ];
    $('hidden-list').replaceChildren(...rows.map(({ kind, id, item }) => {
      const row = document.createElement('div');
      row.className = 'choice-row';
      if (kind === 'channel') row.append(poster('choice-logo', item?.logo, 'channel'));
      const name = document.createElement('span');
      name.className = 'choice-name';
      name.textContent = kind === 'channel' ? (item?.n || t('hidden.gone')) : this.categoryName(id);
      const where = document.createElement('span');
      where.className = 'choice-count';
      where.textContent = t(kind === 'channel' ? 'hidden.channel' : 'hidden.category');
      const back = document.createElement('button');
      back.type = 'button';
      back.className = 'ghost';
      back.textContent = t('hidden.show');
      back.setAttribute('aria-label', t('hidden.show.name', { name: name.textContent }));
      back.addEventListener('click', async () => {
        const key = kind === 'channel' ? 'hiddenChannels' : 'hiddenCategories';
        this.prefs = { ...this.prefs, [key]: this.prefs[key].filter((h) => h !== id) };
        await this.onChange(this.prefs);
        if (!this.prefs.hiddenChannels.length && !this.prefs.hiddenCategories.length) this.dialog.close();
        else this.render();
      });
      row.append(name, where, back);
      return row;
    }));
    $('hidden-empty').hidden = rows.length > 0;
    $button('hidden-all').disabled = !rows.length;
  }
}
