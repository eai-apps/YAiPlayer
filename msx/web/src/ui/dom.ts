export type Kid = Node | string | null | undefined | false | Kid[];
export interface FEl extends HTMLElement { _ok?: () => void; _hold?: () => void; _key?: (dir: string) => boolean; _focus?: () => void; _enter?: () => void }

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
export function rem(): number { return parseFloat(document.documentElement.style.fontSize) || 16; }

function initials(name: string): string {
  var w = name.replace(/[^\wа-яё ]/gi, " ").trim().split(/\s+/);
  return (w.length > 1 ? w[0].charAt(0) + (/^\d+$/.test(w[1]) ? w[1].slice(0, 3) : w[1].charAt(0)) : w[0].slice(0, 2)).toUpperCase();
}
/** Picture with a quiet neon placeholder: a missing or broken poster never leaves a hole. */
export function art(cls: string, src: string, name: string): FEl {
  var c = 0;
  for (var i = 0; i < name.length; i++) c = (c * 31 + name.charCodeAt(i)) % 6;
  var el = h(cls + " art a" + c, h("art-t", initials(name)));
  if (src) {
    var im = document.createElement("img");
    im.alt = "";
    im.onload = function () { el.classList.add("has"); };
    im.onerror = function () { if (im.parentNode) im.parentNode.removeChild(im); };
    im.src = src;
    el.appendChild(im);
  }
  return el;
}
