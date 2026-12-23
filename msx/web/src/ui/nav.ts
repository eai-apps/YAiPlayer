import { FEl } from "./dom";
import { FocusRect, pickNext, Dir } from "../input/focus-engine";

var root: HTMLElement;
var cur: FEl | null = null;
export function initNav(r: HTMLElement): void { root = r; }

/** The top open layer (dialog over player over screen) gets the keys, nothing below it. */
export function layer(): HTMLElement {
  var l = root.querySelectorAll(".layer");
  for (var i = l.length - 1; i >= 0; i--) if (!l[i].classList.contains("off")) return l[i] as HTMLElement;
  return root;
}
export function current(): FEl | null { return cur && layer().contains(cur) ? cur : null; }

export function focus(el: FEl | null, quiet?: boolean): void {
  if (!el) return;
  if (cur && cur !== el) cur.classList.remove("on");
  cur = el;
  el.classList.add("on");
  if (!quiet) reveal(el);
  var a = document.activeElement as HTMLElement;
  if (a && a.tagName === "INPUT" && !el.contains(a)) a.blur();
  var rail = root.querySelector(".rail");
  if (rail) rail.classList[rail.contains(el) ? "add" : "remove"]("open");
  if (el._focus) el._focus();
}
export function focusId(id: string): boolean {
  var el = layer().querySelector('[data-fid="' + id.replace(/["\\]/g, "") + '"]') as FEl | null;
  if (el) focus(el);
  return !!el;
}
export function focusFirst(id?: string | null): void {
  if (id && focusId(id)) return;
  var l = layer();
  var el = (l.querySelector("[data-first]") || l.querySelector(".cols .f, .sy .f, .center .f") || l.querySelector(".main .f") || l.querySelector(".f")) as FEl | null;
  if (el) focus(el); else cur = null;
}

function reveal(el: HTMLElement): void {
  var p = el.parentNode as HTMLElement;
  var pad = 0;
  while (p && p !== root && p.classList) {
    if (p.classList.contains("sy") || p.classList.contains("sx")) {
      var a = el.getBoundingClientRect(), b = p.getBoundingClientRect();
      if (p.classList.contains("sy")) {
        pad = Math.min(b.height * 0.18, 140);
        if (a.top < b.top + pad) p.scrollTop -= b.top + pad - a.top;
        else if (a.bottom > b.bottom - pad) p.scrollTop += a.bottom - b.bottom + pad;
      } else {
        pad = Math.min(b.width * 0.12, 160);
        if (a.left < b.left + pad) p.scrollLeft -= b.left + pad - a.left;
        else if (a.right > b.right - pad) p.scrollLeft += a.right - b.right + pad;
      }
    }
    p = p.parentNode as HTMLElement;
  }
}

export function move(dir: Dir): boolean {
  var c = current();
  if (!c) { focusFirst(); return true; }
  var p: any = c;
  while (p && p !== root) { if (p._key && p._key(dir)) return true; p = p.parentNode; }
  var nodes = layer().querySelectorAll(".f");
  var items: FocusRect[] = [];
  for (var i = 0; i < nodes.length; i++) {
    var b = nodes[i].getBoundingClientRect();
    if (b.width < 2 || b.height < 2) continue;
    var clip = (nodes[i].parentNode as HTMLElement).classList.contains("vl-in") ? (nodes[i].parentNode!.parentNode as HTMLElement).getBoundingClientRect() : null;
    if (clip && nodes[i] !== c && (b.bottom > clip.bottom + 4 || b.top < clip.top - 4)) continue; // rows scrolled out of a list
    items.push({ id: nodes[i] === c ? "@" : String(i), left: b.left, top: b.top, right: b.right, bottom: b.bottom, el: nodes[i] as HTMLElement });
  }
  var n: FocusRect | null = null;
  var zone = dir === "left" || dir === "right" ? (c as any).closest(".cols") : null; // sideways: the neighbouring column first
  if (zone) n = pickNext(items.filter(function (x) { return zone.contains(x.el); }), "@", dir);
  if (!n) n = pickNext(items, "@", dir);
  if (!n) return false;
  var home = (n.el as any).closest ? (n.el as any).closest("[data-group]") : null;
  if (home && !home.contains(c)) { // entering a column or the menu lands on its chosen item
    var keep = home.querySelector(".f.sel") as FEl | null;
    if (keep) { focus(keep); return true; }
  }
  var list = (n.el as any).closest ? (n.el as any).closest(".vl") : null;
  if (list && !list.contains(c) && list._enter) { list._enter(); return true; } // a list remembers its own place
  focus(n.el as FEl);
  return true;
}
export function press(): void { var c = current(); if (c && c._ok) c._ok(); }
export function hit(t: EventTarget | null): FEl | null {
  var e = t as HTMLElement | null;
  while (e && e !== root) { if (e.classList && e.classList.contains("f")) return layer().contains(e) ? e as FEl : null; e = e.parentNode as HTMLElement; }
  return null;
}
