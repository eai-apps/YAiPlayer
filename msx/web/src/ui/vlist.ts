import { h, FEl, clear, rem } from "./dom";
import { focus, current } from "./nav";

export interface VOpts { cls?: string; count: number; row: number; cols?: number; item: (i: number) => FEl; onEnd?: () => void; seen?: (from: number, to: number) => void }
/** A list or grid of any length: only the rows on the screen exist. Works with the remote, wheel and touch. */
export interface VList { el: FEl; show(i: number, take?: boolean): void; set(count: number, item?: (i: number) => FEl): void; redraw(): void; index(): number; each(fn: (el: FEl) => void): void }

export function vlist(o: VOpts): VList {
  var inner = h("vl-in");
  var el = h("vl " + (o.cls || ""), inner);
  var cols = o.cols || 1, at = 0, live: { [i: number]: FEl } = {}, count = o.count, item = o.item, still = 0, span = [0, 0];
  function rowPx(): number { return o.row * rem(); }
  function draw(): void {
    var rh = rowPx();
    var from = Math.max(0, Math.floor(el.scrollTop / rh) - 2) * cols;
    var to = Math.min(count, (Math.ceil((el.scrollTop + (el.clientHeight || 800)) / rh) + 2) * cols);
    inner.style.height = Math.ceil(count / cols) * rh + "px";
    for (var k in live) if (+k < from || +k >= to) { if (live[k] !== current()) { inner.removeChild(live[k]); delete live[k]; } }
    for (var i = from; i < to; i++) {
      if (live[i]) continue;
      var x = live[i] = item(i);
      x.style.position = "absolute";
      x.style.top = Math.floor(i / cols) * o.row + "rem";
      if (cols > 1) { x.style.left = (i % cols) * 100 / cols + "%"; x.style.width = 100 / cols + "%"; }
      (function (n: number) { var was = x._focus; x._focus = function () { at = n; if (was) was(); }; })(i);
      inner.appendChild(x);
    }
    if (o.onEnd && count && to >= count) o.onEnd();
    if (o.seen && count) { span = [from, to]; if (!still) still = window.setTimeout(function () { still = 0; if (el.parentNode) o.seen!(span[0], span[1]); }, 200); }
  }
  function show(i: number, take?: boolean): void {
    if (!count) return;
    at = Math.max(0, Math.min(count - 1, i));
    inner.style.height = Math.ceil(count / cols) * rowPx() + "px"; // a new list must be tall enough to be scrolled
    var rh = rowPx(), top = Math.floor(at / cols) * rh, view = el.clientHeight, edge = Math.min(rh, Math.max(0, (view - rh) / 2));
    if (top - edge < el.scrollTop) el.scrollTop = Math.max(0, top - edge);
    else if (top + rh + edge > el.scrollTop + view) el.scrollTop = top + rh + edge - view;
    draw();
    var x = live[at];
    if (x) fit(x);
    if (take && x) focus(x, true);
  }
  /** Old TV engines may size rows differently from the arithmetic above: what is really drawn decides, and the row stays on the screen. */
  function fit(x: FEl): void {
    var a = x.getBoundingClientRect(), b = el.getBoundingClientRect(), bottom = Math.min(b.bottom, window.innerHeight || b.bottom);
    if (!a.height || bottom - b.top < a.height) return;
    var pad = Math.min(a.height * 0.5, (bottom - b.top - a.height) / 2), by = a.bottom > bottom - pad ? a.bottom - bottom + pad : a.top < b.top + pad ? a.top - b.top - pad : 0;
    if (Math.abs(by) > 2) { el.scrollTop += by; draw(); }
  }
  var wait = 0;
  el.addEventListener("scroll", function () { if (!wait) wait = window.requestAnimationFrame(function () { wait = 0; draw(); }); });
  el._key = function (d) {
    var c = current();
    if (c) for (var k in live) if (live[k] === c) at = +k;
    if (d === "up" && at >= cols) { show(at - cols, true); return true; }
    if (d === "down") {
      if (at + cols < count) { show(at + cols, true); return true; }
      if (Math.floor(at / cols) < Math.floor((count - 1) / cols)) { show(count - 1, true); return true; }
    }
    if ((d === "left" || d === "right") && el._side && el._side(d)) return true;
    if (cols > 1 && d === "left" && at % cols) { show(at - 1, true); return true; }
    if (cols > 1 && d === "right" && at % cols < cols - 1 && at + 1 < count) { show(at + 1, true); return true; }
    return false;
  };
  el._enter = function () { show(at, true); };
  function reset(): void { var c = current(); var had = !!c && el.contains(c); live = {}; clear(inner); draw(); if (had && live[at]) focus(live[at], true); }
  return {
    el: el, show: show, redraw: reset, index: function () { return at; }, each: function (fn) { for (var k in live) fn(live[k]); },
    set: function (c, it) { var grow = c > count && !it; count = c; if (it) { item = it; at = 0; el.scrollTop = 0; } if (grow) draw(); else reset(); }
  };
}
