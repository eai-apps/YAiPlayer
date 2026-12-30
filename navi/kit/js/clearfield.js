// @ts-check
// A cross at the right end of every field that has words in it, as the
// search field in the top bar has (#search-clear, js/cataloguesearch.js):
// one press empties the field. Asked for with a television in mind, where
// a word is taken away a letter at a time on the on-screen keyboard, and
// given to every field everywhere so that they all behave as one.
//
// The cross is a button put after its field and laid over the field's end
// by its place within the same positioned ancestor, so that no field needs
// a wrapper and no layout changes: a button out of the flow takes no room
// in a row or a grid. The field makes room for it at its end.
// Under a remote it lies within the field's box, which js/remote.js reads
// as "Right from the field".

import { t } from './i18n.js';

const FIELDS = 'input[type="search"], input[type="text"], input[type="url"], input[type="email"], input[type="password"]';
/** Each field's cross. */
const crosses = new WeakMap();
/** The fields that have one, to place again when the window changes. */
const known = new Set();
const sizes = new ResizeObserver((entries) => { for (const { target } of entries) place(/** @type {HTMLInputElement} */ (target)); });

/** The fields this is for: not the top bar's, which has its own cross, nor one that cannot be written in. */
const wanted = (/** @type {Element} */ node) => node instanceof HTMLInputElement && node.matches(FIELDS) && node.id !== 'search' && !node.readOnly;

function place(/** @type {HTMLInputElement} */ field) {
  const cross = crosses.get(field);
  if (!cross) return;
  // Not in a field too short to spare the room: a phone's port field showed
  // "87…" of 8790 beside its cross, and what cannot be read is no gain.
  const shown = Boolean(field.value) && !field.disabled && field.getClientRects().length > 0 && field.offsetWidth >= 130;
  cross.hidden = !shown;
  // Room for it at the field's end, set here as each kind of field has a
  // padding of its own that a class would have to outrank.
  // A password's field has its "show" button at that end already: the cross
  // stands beside it, to its left, and the words keep clear of both.
  const show = /** @type {HTMLElement | null} */ (field.closest('.field-reveal')?.querySelector('button:not(.field-clear)') ?? null);
  const taken = show && show.offsetWidth ? Math.max(0, field.offsetLeft + field.offsetWidth - show.offsetLeft) : 0;
  field.style.paddingInlineEnd = shown ? `${34 + taken}px` : '';
  if (!shown) return;
  cross.title = t('field.clear');
  cross.setAttribute('aria-label', cross.title);
  const size = cross.offsetWidth || 30;
  cross.style.left = `${field.offsetLeft + field.offsetWidth - size - 2 - taken}px`;
  cross.style.top = `${field.offsetTop + (field.offsetHeight - (cross.offsetHeight || size)) / 2}px`;
}

function cross(/** @type {HTMLInputElement} */ field) {
  if (crosses.has(field)) return;
  const button = document.createElement('button');
  button.type = 'button';
  button.className = 'field-clear';
  button.textContent = '×';
  button.hidden = true;
  button.addEventListener('click', (e) => {
    // Inside a label the press would go on to the field as a click of its own.
    e.preventDefault();
    field.value = '';
    field.dispatchEvent(new Event('input', { bubbles: true }));
    field.dispatchEvent(new Event('change', { bubbles: true }));
    field.focus();
  });
  field.after(button);
  // The cross is placed within the field's positioned ancestor, and must
  // scroll with the field: where a pane that scrolls lies between the two
  // (the panels of Settings) the cross stood still while its field moved,
  // and was drawn wherever the field had been, over the dialog's foot too.
  // Such a pane is made that ancestor itself.
  for (let pane = field.parentElement; pane && pane !== field.offsetParent; pane = pane.parentElement) {
    const style = getComputedStyle(pane);
    if (style.position === 'static' && /auto|scroll/.test(style.overflowY + style.overflowX)) { pane.style.position = 'relative'; break; }
  }
  crosses.set(field, button);
  known.add(field);
  sizes.observe(field);
}

/** Every field in sight given its cross, shown or hidden by what the field holds. */
function sync() {
  for (const field of known) if (!field.isConnected) { known.delete(field); sizes.unobserve(field); }
  for (const field of document.querySelectorAll(FIELDS)) {
    if (!wanted(field)) continue;
    cross(/** @type {HTMLInputElement} */ (field));
    place(/** @type {HTMLInputElement} */ (field));
  }
}

/**
 * The crosses kept in step with the fields: at every letter, whenever the
 * focus moves (a form filled by the app says nothing as it is filled, but
 * the focus arrives in its dialog), and when the window changes.
 */
export function wireClearFields() {
  let soon = 0;
  const later = () => { if (!soon) soon = requestAnimationFrame(() => { soon = 0; sync(); }); };
  for (const type of ['input', 'change', 'focusin', 'toggle']) document.addEventListener(type, later, true);
  addEventListener('resize', later);
  later();
}
