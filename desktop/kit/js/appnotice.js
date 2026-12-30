// @ts-check
// A card at the top of the empty player's page that tells of the Android
// app, until it is answered. Google opens an app to everyone only after
// twelve people have tested it for two weeks, and those who already use the
// extension are the likeliest to want it. It goes when the app is public.
//
// No thanks and the cross are the answers, and the card does not come back
// after one. Opening the guide is not: who reads it may want it again.
// That is kept in this browser alone; nobody is recognised, so another
// browser or a new installation shows it again.

import { api, nativeHls } from './browser.js';
import * as store from './config.js';
import { language, t } from './i18n.js';
import { native } from './platform.js';
import { svg } from './svg.js';

// Shown from the third day the player is used: a newcomer has the player
// itself to learn first.
const DAYS = 3;

let due = false;

const locked = (/** @type {() => Promise<any>} */ task) => (navigator.locks ? navigator.locks.request('yai-app-notice', task) : task());

/** The guide on the site, in the player's language. */
export const appGuide = (/** @type {string} */ lang) => 'https://yaiplayer.pages.dev/#/download';

/** Counts the day, and finds out whether the card's time has come. Not in
 *  the apps, which are what it tells of, nor on an iPhone (Orion). */
export async function countDay() {
  return;   // YAiPlayer: the card about the other app is not shown
  // Answered in another tab, it goes from this one when the page is next drawn.
  api.storage.onChanged.addListener((/** @type {any} */ changes) => { if (changes.ui?.newValue?.appNotice?.answered) due = false; });
  await locked(async () => {
    const { appNotice = {} } = await store.loadUiState();
    if (appNotice.answered) return;
    const today = new Date().toDateString();
    const days = appNotice.last === today ? appNotice.days : (appNotice.days || 0) + 1;
    await store.saveUiState({ appNotice: { days, last: today } });
    due = days >= DAYS;
  });
}

/**
 * The card, until it is answered.
 * @param {() => void} redraw draws the page again
 * @returns {HTMLElement|null}
 */
export const appNotice = (redraw) => (due ? card(redraw) : null);

function card(/** @type {() => void} */ redraw) {
  const box = document.createElement('section');
  box.className = 'app-notice';
  const mark = document.createElement('span');
  mark.className = 'app-notice-mark';
  mark.append(svg('<rect x="2" y="4" width="17" height="11.5" rx="1.8"/><path d="M7 19h6"/><rect x="15.5" y="9" width="6.5" height="11.5" rx="1.6" class="front"/><path d="M18 18h1.5"/>', '0 0 24 24'));
  const words = document.createElement('div');
  const title = document.createElement('h3');
  title.textContent = t('app.notice.title');
  const text = document.createElement('p');
  text.textContent = t('app.notice.text');
  words.append(title, text);
  const buttons = document.createElement('div');
  buttons.className = 'app-notice-buttons';
  const close = () => {
    due = false;
    locked(() => store.saveUiState({ appNotice: { answered: true } }));
    redraw();
  };
  const guide = document.createElement('a');
  guide.className = 'primary';
  guide.href = appGuide(language());
  guide.target = '_blank';
  guide.rel = 'noopener';
  guide.textContent = t('app.notice.go');
  const no = document.createElement('button');
  no.type = 'button';
  no.className = 'ghost';
  no.textContent = t('app.notice.no');
  no.addEventListener('click', close);
  buttons.append(guide, no);
  // The dialogs' own cross, for whoever looks for one: the same answer as No.
  const cross = document.createElement('button');
  cross.type = 'button';
  cross.className = 'modal-close';
  cross.title = t('modal.close');
  cross.setAttribute('aria-label', t('modal.close'));
  cross.append(svg('<path d="m5 5 10 10M15 5 5 15"/>'));
  cross.addEventListener('click', close);
  box.append(mark, words, buttons, cross);
  return box;
}
