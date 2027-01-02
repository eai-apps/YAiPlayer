export type Kid = Node | string | null | undefined | false | Kid[];
export interface FEl extends HTMLElement { _ok?: () => void; _hold?: () => void; _key?: (dir: string) => boolean; _focus?: () => void; _enter?: () => void; _side?: (dir: string) => boolean; _epg?: () => void }

export function h(cls: string, ...kids: Kid[]): FEl { return add(document.createElement("div"), cls, kids); }
export function add(el: HTMLElement, cls: string, kids: Kid[]): FEl {
  if (cls) el.className = cls;
  kids.forEach(function put(k: Kid) {
    if (!k) return;
    if (Array.isArray(k)) k.forEach(put);
    else el.appendChild(typeof k === "string" ? document.createTextNode(k) : k);
  });
  return el as FEl;
}
var n = 0;
/** Something the remote can land on and OK, a click or a tap can press: one and the same function for all. */
export function f(cls: string, id: string, ok: () => void, ...kids: Kid[]): FEl {
  var el = add(document.createElement("div"), "f " + cls, kids);
  el.setAttribute("data-fid", id || "x" + ++n);
  el.setAttribute("role", "button");
  el._ok = ok;
  return el;
}
export function clear(el: Node): void { while (el.firstChild) el.removeChild(el.firstChild); }
export function fmt(sec: number): string {
  if (!isFinite(sec) || sec < 0) sec = 0;
  var s = Math.floor(sec), hh = Math.floor(s / 3600), m = Math.floor(s % 3600 / 60), x = s % 60;
  return (hh ? hh + ":" + (m < 10 ? "0" : "") : "") + m + ":" + (x < 10 ? "0" : "") + x;
}
export function hm(t: number): string { var d = new Date(t); return ("0" + d.getHours()).slice(-2) + ":" + ("0" + d.getMinutes()).slice(-2); }
/** The size the TV really uses: some raise or round the one that was asked for. */
export function rem(): number { var d = document.documentElement; return parseFloat(getComputedStyle(d).fontSize) || parseFloat(d.style.fontSize) || 16; }

function initials(name: string): string {
  var w = name.replace(/[^\wа-яё ]/gi, " ").trim().split(/\s+/);
  return (w.length > 1 ? w[0].charAt(0) + (/^\d+$/.test(w[1]) ? w[1].slice(0, 3) : w[1].charAt(0)) : w[0].slice(0, 2)).toUpperCase();
}
/** Picture with a quiet neon placeholder: a missing or broken poster never leaves a hole. */
export function art(cls: string, src: string, name: string): FEl {
  var c = 0;
  for (var i = 0; i < name.length; i++) c = (c * 31 + name.charCodeAt(i)) % 6;
  var el = h(cls + " art a" + c, h("art-t", initials(name)));
  if (src) { if (seen[src] === 1) picture(el, src); else if (!seen[src]) { queue.push({ el: el, src: src, n: 0 }); later(80); } }
  return el;
}

/** A channel's icon: nothing at all where there is none, no square with letters. */
export function icoArt(cls: string, src: string, name: string): FEl {
  var el = art(cls, src, name);
  el.classList.add("ico-a");
  return el;
}

// Pictures wait until the remote is still and come a few at a time, the newest first; for rows already gone, never.
var seen: { [src: string]: number } = {}, queue: { el: FEl; src: string; n: number }[] = [], loading = 0, timer = 0, moved = 0;
export function touched(): void { moved = Date.now(); }
function later(ms: number): void { if (!timer) timer = window.setTimeout(pump, ms); }
function picture(el: FEl, src: string, end?: () => void): void {
  var im = document.createElement("img"), fin = function () { if (end) end(); end = undefined; };
  im.alt = "";
  im.setAttribute("decoding", "async");
  im.onload = function () {
    seen[src] = 1; el.classList.add("has"); fin();
    // a list where some channels do have a picture keeps the room for it in every row, so the names stand in one line
    for (var p = el.parentNode as HTMLElement | null; p && p.classList; p = p.parentNode as HTMLElement | null)
      if (p.classList.contains("vl") || p.classList.contains("fav-g")) { p.classList.add("logos"); break; }
  };
  im.onerror = function () { seen[src] = 2; if (im.parentNode) im.parentNode.removeChild(im); fin(); };
  if (end) setTimeout(fin, 8000);
  im.src = src;
  el.appendChild(im);
}
function pump(): void {
  timer = 0;
  var rest = 160 - (Date.now() - moved);
  if (rest > 0) { later(rest); return; }
  if (queue.length > 200) queue = queue.slice(-120);
  var again: typeof queue = [];
  while (loading < 5 && queue.length) {
    var q = queue.pop()!;
    if (!document.body.contains(q.el)) { if (q.n++ < 3) again.push(q); continue; }
    loading++;
    picture(q.el, q.src, function () { loading--; later(0); });
  }
  queue = again.concat(queue);
  if (again.length) later(200);
}
