// @ts-check
// A small menu of actions for one row: a channel made a favourite or not,
// or hidden.
//
// It opens from the ⋯ on the row, from a right click on the row, and from
// the keyboard on the row the list stands on (the context-menu key or
// Shift+F10), so that every action has a way in for the mouse, the touch
// screen and the keys alike. It is a popover in the top layer, placed
// beside what opened it, and closes on a choice, Escape, Tab, a press
// outside it or a scroll. The press that closes it does nothing else: on a
// phone nearly everything outside the menu is a row, and closing a menu
// opened by mistake started the channel under the finger.

let open = null;   // { pop, opener, onClose }

/**
 * @param {{ x: number, y: number } | Element} at a point, or the element to sit beside
 * @param {{ label: string, onClick: () => void, danger?: boolean }[]} items
 * @param {{ label?: string, heading?: string, returnFocus?: Element }} [options]
 *        heading: a line over the items that says what is being chosen,
 *        where the items alone (account names, channel names) do not
 */
export function openRowMenu(at, items, { label = '', heading = '', returnFocus = null } = {}) {
  closeRowMenu();
  const pop = document.createElement('div');
  pop.className = 'row-menu';
  pop.setAttribute('popover', 'manual');
  pop.setAttribute('role', 'menu');
  if (label || heading) pop.setAttribute('aria-label', label || heading);
  if (heading) {
    const head = document.createElement('div');
    head.className = 'row-menu-head';
    head.textContent = heading;
    pop.append(head);
  }
  for (const item of items) {
    const button = document.createElement('button');
    button.type = 'button';
    button.className = 'popitem' + (item.danger ? ' danger' : '');
    button.setAttribute('role', 'menuitem');
    button.tabIndex = -1;
    button.textContent = item.label;
    button.addEventListener('click', () => { closeRowMenu({ focus: true }); item.onClick(); });
    pop.append(button);
  }
  pop.addEventListener('keydown', onKey);
  document.body.append(pop);
  open = { pop, returnFocus };
  pop.showPopover();
  place(pop, at);
  pop.querySelector('button')?.focus();
  addEventListener('pointerdown', onOutside, true);
  addEventListener('scroll', onScroll, true);
  addEventListener('resize', onResize);
}

export function closeRowMenu({ focus = false } = {}) {
  if (!open) return;
  const { pop, returnFocus } = open;
  open = null;
  removeEventListener('pointerdown', onOutside, true);
  removeEventListener('scroll', onScroll, true);
  removeEventListener('resize', onResize);
  if (pop.matches(':popover-open')) pop.hidePopover();
  pop.remove();
  if (focus && returnFocus?.isConnected) returnFocus.focus({ preventScroll: true });
}

// Taller than any row or button: a card.
const TALL = 120;

function place(pop, at) {
  const margin = 8;
  const box = pop.getBoundingClientRect();
  let x, y;
  if (at instanceof Element) {
    const r = at.getBoundingClientRect();
    if (r.height > TALL) {
      // A film's card, which has no menu button of its own (a remote's OK
      // held down, the menu key): beside the card, level with its top,
      // on the other side where the window ends. Under it, as under a
      // row's button, the menu lay a cover's height away, over the cards
      // of the next line.
      x = r.right + 4 + box.width <= innerWidth - margin ? r.right + 4 : r.left - box.width - 4;
      y = r.top;
    } else {
      x = r.right - box.width;
      y = r.bottom + 4;
      if (y + box.height > innerHeight - margin) y = r.top - box.height - 4;
    }
  } else {
    ({ x, y } = at);
    if (y + box.height > innerHeight - margin) y -= box.height;
  }
  pop.style.left = `${Math.round(Math.min(Math.max(margin, x), innerWidth - box.width - margin))}px`;
  pop.style.top = `${Math.round(Math.min(Math.max(margin, y), innerHeight - box.height - margin))}px`;
}

function onOutside(e) {
  if (!open || open.pop.contains(e.target)) return;
  closeRowMenu();
  // The primary button only: a right click on another row opens that
  // row's menu, by its contextmenu event.
  if (e.button === 0) swallowClick();
}

/**
 * The click that the press under way would end in is taken, once: for as
 * long as the press lasts, however long it is held, and not past it. A
 * press that becomes a scroll ends in pointercancel and no click. The
 * click of one that is lifted comes with its pointerup under a mouse and
 * some time after it under a finger (WebKit on an iPhone: a watch taken
 * down a turn after the pointerup had gone before the click came, and the
 * row played), so the watch stays for a moment after the lift, and goes
 * at the latest when the next press begins.
 */
function swallowClick() {
  let timer = 0;
  const swallow = (e) => { e.preventDefault(); e.stopPropagation(); done(); };
  const done = () => {
    clearTimeout(timer);
    removeEventListener('click', swallow, true);
    removeEventListener('pointercancel', done, true);
    removeEventListener('pointerdown', done, true);
    removeEventListener('pointerup', lifted, true);
  };
  const lifted = () => { timer = setTimeout(done, 700); };
  addEventListener('click', swallow, true);
  addEventListener('pointercancel', done, true);
  addEventListener('pointerdown', done, true);
  addEventListener('pointerup', lifted, true);
}
function onScroll(e) { if (open && !open.pop.contains(e.target)) closeRowMenu(); }
function onResize() { closeRowMenu(); }

function onKey(e) {
  // The keys are the menu's while it is open: the list underneath must not
  // move, and Escape closes the menu rather than whatever lies beneath it.
  e.stopPropagation();
  const buttons = [...open.pop.querySelectorAll('button')];
  const at = buttons.indexOf(document.activeElement);
  const go = (i) => { e.preventDefault(); buttons[(i + buttons.length) % buttons.length].focus(); };
  if (e.key === 'ArrowDown') go(at + 1);
  else if (e.key === 'ArrowUp') go(at - 1);
  else if (e.key === 'Home') go(0);
  else if (e.key === 'End') go(buttons.length - 1);
  else if (e.key === 'Escape') { e.preventDefault(); closeRowMenu({ focus: true }); }
  else if (e.key === 'Tab') { e.preventDefault(); closeRowMenu({ focus: true }); }
}
