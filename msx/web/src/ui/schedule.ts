// Programme list of one channel, past and future: the same in the guide, and over the picture in the player.
import { Source } from "../app/state";
import { L } from "../app/i18n";
import { Channel } from "../data/catalog";
import { ask, backDays, progs, waiting, Prog } from "../data/epg";
import { recorded } from "../data/catchup";
import { h, f, FEl, clear, hm } from "./dom";
import { icon } from "./icons";
import { current, focus, focusId } from "./nav";
import { toast } from "./layers";
import { vlist, VList } from "./vlist";

export interface Schedule { el: FEl; update(): void; channel(c: Channel): void; enter(): void }
function dayStart(t: number): number { var d = new Date(t); d.setHours(0, 0, 0, 0); return d.getTime(); }
export function dayName(t: number): string {
  var n = Math.round((dayStart(t) - dayStart(Date.now())) / 86400000), d = new Date(t);
  if (n === 0) return L("Сегодня", "Today", "Heute");
  if (n === -1) return L("Вчера", "Yesterday", "Gestern");
  if (n === 1) return L("Завтра", "Tomorrow", "Morgen");
  return [L("Вс", "Sun", "So"), L("Пн", "Mon", "Mo"), L("Вт", "Tue", "Di"), L("Ср", "Wed", "Mi"), L("Чт", "Thu", "Do"), L("Пт", "Fri", "Fr"), L("Сб", "Sat", "Sa")][d.getDay()] + " " + ("0" + d.getDate()).slice(-2) + "." + ("0" + (d.getMonth() + 1)).slice(-2);
}
function bar(p: Prog): FEl { var i = h("fill"); i.style.width = Math.max(0, Math.min(100, (Date.now() - p.a) / (p.b - p.a) * 100)) + "%"; return h("track", i); }

/** pick: what was chosen and whether it is on air now. at: start of the programme to stand on, 0 for the one on air. */
export function schedule(s: Source, first: Channel, pick: (c: Channel, p: Prog, now: boolean) => void, at?: number, side?: boolean): Schedule {
  var c = first, all: Prog[] = [], days: number[] = [], list: VList | null = null, day = 0, wanted = false;
  var chips = h("days"), body = h("sch-b"), el = h("sch", chips, body);
  function onAir(): number { for (var i = 0, n = 0, t = Date.now(); i < all.length; i++) { if (all[i].a <= t) n = i; else return n; } return Math.max(0, all.length - 1); }
  function mark(i: number): void {
    var d = all[i] ? dayStart(all[i].a) : 0;
    if (d === day) return;
    day = d;
    for (var k = 0; k < chips.children.length; k++) chips.children[k].classList[days[k] === d ? "add" : "remove"]("sel");
    var x = chips.querySelector(".sel") as HTMLElement | null;
    if (x) chips.scrollLeft = x.offsetLeft - (chips.clientWidth - x.offsetWidth) / 2;
  }
  function jump(d: number): void {
    if (!list) return;
    var i = d === dayStart(Date.now()) ? onAir() : 0;
    if (d !== dayStart(Date.now())) while (i < all.length - 1 && dayStart(all[i].a) < d) i++;
    list.show(i, true);
    mark(i);
  }
  function row(i: number): FEl {
    var p = all[i], t = Date.now(), now = p.a <= t && p.b > t, past = p.b <= t, can = recorded(c, p), at0 = !!at && p.a === at;
    var x = f("pr" + (now ? " now" : "") + (past && !can ? " old" : "") + (at0 ? " sel" : ""), "p-" + i, function () {
      if (now || (past && can)) pick(c, p, now);
      else toast(past ? c.arch ? L("Эта передача уже вышла из архива", "This programme has left the archive", "Nicht mehr im Archiv") : L("У этого канала нет архива", "This channel has no archive", "Dieser Kanal hat kein Archiv") : L("Передача ещё не началась", "This programme has not started yet", "Sendung hat noch nicht begonnen"));
    }, h("pr-h", hm(p.a), h("dim small", dayName(p.a))), h("pr-b", h("pr-t", p.t), now ? bar(p) : p.d ? h("dim one", p.d) : null), past && can ? h("pr-go", icon("archive")) : now ? h("pr-go", icon("play")) : null);
    x._focus = function () { mark(i); };
    return x;
  }
  function draw(): void {
    var had = el.contains(current()), was = had && list ? all[list.index()] : null, from = dayStart(Date.now()) - backDays(c) * 86400000;
    var fresh = progs(s.id, c).filter(function (p) { return p.b > from; });
    if (list && fresh.length && fresh.length === all.length && fresh[0].a === all[0].a && fresh[fresh.length - 1].a === all[all.length - 1].a) return;
    all = fresh; days = []; day = 0; list = null;
    clear(chips); clear(body);
    if (!all.length) {
      body.appendChild(h("center", waiting(s.id) ? h("spin") : h("bubble", icon("guide")), h("dim", waiting(s.id) ? L("Программа загружается", "The guide is loading", "Programm wird geladen") : L("Для этого канала программы нет", "No guide for this channel", "Kein Programm für diesen Kanal"))));
      return;
    }
    all.forEach(function (p) { var d = dayStart(p.a); if (days[days.length - 1] !== d) days.push(d); });
    days.forEach(function (d, i) { chips.appendChild(f("chip", "d-" + i, function () { jump(d); }, dayName(d + 43200000))); });
    var v = list = vlist({ cls: "pl", count: all.length, row: 4.4, item: row });
    v.el._side = function (d) {
      if (d === "left" && !side) return false;
      var i = days.indexOf(day);
      if (side) { var n = days[i + (d === "left" ? -1 : 1)]; if (n) jump(n); return true; }
      return focusId("d-" + Math.max(0, i));
    };
    body.appendChild(v.el);
    var to = onAir();
    if (at) all.forEach(function (p, i) { if (p.a === at) to = i; });
    if (was) all.forEach(function (p, i) { if (p.a <= was!.a) to = i; });
    v.show(to, had || (wanted && (!current() || !document.body.contains(current()) || !!side)));
    wanted = false;
    mark(to);
  }
  chips._key = function (d) { if (d === "down" && list) { list.show(list.index(), true); return true; } return false; };
  draw();
  ask(s, c, true).then(draw);
  return {
    el: el, update: draw,
    channel: function (n) { if (n === c) return; c = n; at = 0; list = null; all = []; draw(); ask(s, n, true).then(function () { if (c === n) draw(); }); },
    enter: function () { if (list) list.show(list.index(), true); else { wanted = true; var x = el.querySelector(".f") as FEl | null; if (x) focus(x); } }
  };
}
