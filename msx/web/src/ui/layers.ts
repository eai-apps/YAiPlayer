import { h, f, FEl, Kid, clear } from "./dom";
import { icon } from "./icons";
import { focus, focusFirst, focusId, current } from "./nav";
import { L } from "../app/i18n";
import { isTv } from "../player/engines";
import { platform } from "../player/external";

var root: HTMLElement;
var stack: { el: FEl; back: FEl | null; onClose?: () => void }[] = [];
var toastEl: FEl | null = null, toastT = 0;
export function initLayers(r: HTMLElement): void { root = r; }

export function toast(msg: string): void {
  if (toastEl && toastEl.parentNode) toastEl.parentNode.removeChild(toastEl);
  toastEl = h("toast glass", msg);
  root.appendChild(toastEl);
  clearTimeout(toastT);
  toastT = window.setTimeout(function () { if (toastEl && toastEl.parentNode) toastEl.parentNode.removeChild(toastEl); toastEl = null; }, 3200);
}

export function dialog(cls: string, kids: Kid[], onClose?: () => void): FEl {
  var box = h("dlg glass " + cls, kids);
  var el = h("layer veil", box);
  el.addEventListener("click", function (e) { if (e.target === el) closeTop(); });
  stack.push({ el: el, back: current(), onClose: onClose });
  root.appendChild(el);
  focusFirst();
  return el;
}
export function closeTop(): boolean {
  var d = stack.pop();
  if (!d) return false;
  if (d.el.parentNode) d.el.parentNode.removeChild(d.el);
  if (d.onClose) d.onClose();
  if (d.back && root.contains(d.back)) focus(d.back, true); else focusFirst();
  return true;
}
export function closeAll(): void { while (closeTop()) { /* next */ } }
export function hasDialog(): boolean { return stack.length > 0; }

export interface Opt { label: string; note?: string; on?: boolean; ico?: string; run: () => void; stay?: boolean }
export function menu(title: string, opts: Opt[], text?: string): void {
  var list = h("sy menu-list", opts.map(function (o, i) {
    var el = f("opt" + (o.on ? " sel" : ""), "opt-" + i, function () { if (!o.stay) closeTop(); o.run(); },
      o.ico ? icon(o.ico) : null, h("opt-t", h("opt-l", o.label), o.note ? h("opt-n", o.note) : null), o.on ? icon("check", "mark") : null);
    if (o.on) el.setAttribute("data-first", "1");
    return el;
  }));
  dialog("menu", [h("h2", title), text ? h("txt", text) : null, list]);
}
export function confirm(title: string, text: string, yes: string, run: () => void): void {
  dialog("ask", [h("h2", title), text ? h("txt", text) : null, h("row", 
    f("btn pri", "ask-yes", function () { closeTop(); run(); }, yes),
    (function () { var b = f("btn", "ask-no", function () { closeTop(); }, L("Отмена", "Cancel", "Abbrechen")); b.setAttribute("data-first", "1"); return b; })())]);
}

export interface Field { el: FEl; input: HTMLInputElement; val(): string }
/** A real text field. On a computer it is typed into directly; on a TV OK opens the large keyboard. */
export function field(id: string, label: string, hint: string, value: string, secret?: boolean, done?: () => void): Field {
  var i = document.createElement("input");
  i.type = secret ? "password" : "text";
  i.value = value;
  i.placeholder = hint;
  i.autocomplete = "off";
  i.spellcheck = false;
  i.setAttribute("autocapitalize", "off");
  i.setAttribute("aria-label", label);
  if (useKeys()) { i.readOnly = true; i.tabIndex = -1; }
  var el = f("field", id, function () {
    if (useKeys()) keyboard(label, i.value, !!secret, function (v) { i.value = v; if (done) done(); });
    else i.focus();
  }, h("field-l", label), i);
  return { el: el, input: i, val: function () { return i.value.trim(); } };
}
export function useKeys(): boolean { return isTv() || platform() === "android" || /[?&]keys=1/.test(location.search); }

var ROWS: { [k: string]: string[] } = {
  abc: ["1234567890", "qwertyuiop", "asdfghjkl@", "zxcvbnm.-_", ":/?&=%+#~!"],
  абв: ["1234567890", "йцукенгшщзхъ", "фывапролджэё", "ячсмитьбю.-_", ":/?&=%+#~!"]
};
export function keyboard(title: string, value: string, secret: boolean, ok: (v: string) => void, live?: (v: string) => void, first?: string): void {
  var set = first || "abc", caps = false, v = value;
  var show = h("kb-v"), keys = h("kb-keys");
  function draw(): void { show.textContent = (secret ? v.replace(/./g, "•") : v) || " "; if (live) live(v); }
  function key(id: string, cls: string, run: () => void, ...k: Kid[]): FEl { return f("key " + cls, id, function () { run(); draw(); }, k); }
  function layout(): void {
    clear(keys);
    ROWS[set].forEach(function (r) {
      keys.appendChild(h("kb-r", r.split("").map(function (c) { var x = caps ? c.toUpperCase() : c; return key("k-" + c, "", function () { v += x; }, x); })));
    });
    keys.appendChild(h("kb-r",
      key("k-caps", "wide" + (caps ? " sel" : ""), function () { caps = !caps; layout(); focusId("k-caps"); }, "Aa"),
      key("k-lang", "wide", function () { set = set === "abc" ? "абв" : "abc"; layout(); focusId("k-lang"); }, set === "abc" ? "АБВ" : "ABC"),
      set === "abc" ? [key("k-http", "wide", function () { v += "http://"; }, "http://"), key("k-com", "wide", function () { v += ".com"; }, ".com")] : null,
      key("k-sp", "space", function () { v += " "; }, L("пробел", "space", "Leertaste")),
      key("k-bs", "wide", function () { v = v.slice(0, -1); }, "⌫"),
      f("key wide pri", "k-ok", function () { closeTop(); ok(v); }, L("Готово", "Done", "Fertig"))));
  }
  layout();
  var d = dialog("kb", [h("kb-h", title), show, keys]);
  (d as any)._type = function (c: string) { if (c === "\b") v = v.slice(0, -1); else if (c === "\n") { closeTop(); ok(v); return; } else v += c; draw(); };
  draw();
  focusId(set === "abc" ? "k-q" : "k-й");
}
/** Letters from a real keyboard or a paste go into the open on-screen one. */
export function typeInto(c: string): boolean {
  var d: any = stack.length ? stack[stack.length - 1].el : null;
  if (!d || !d._type) return false;
  d._type(c);
  return true;
}
