import { S, curSource, isFav, toggleFav, recentOf, Source, Recent, Fav, mySources } from "../app/state";
import { L } from "../app/i18n";
import { h, f, FEl, Kid, art, icoArt, clear, hm, fmt } from "../ui/dom";
import { icon } from "../ui/icons";
import { vlist, VList } from "../ui/vlist";
import { current, focusFirst } from "../ui/nav";
import { toast, field, keyboard, useKeys } from "../ui/layers";
import { live, vod, details, episodes, Catalog, Channel, Vod, Group, Episode } from "../data/catalog";
import * as portal from "../data/portal";
import { label, sameShow, year } from "../data/titles";
import { ask, look, loadGuide, nowNext, onEpg, Prog } from "../data/epg";
import { schedule } from "../ui/schedule";
import { pic, netText, getTicket } from "../data/net";
import * as player from "../player/player";
import { shell, go, noSource, fillIn, empty, Route } from "./shell";

function soon(fn: () => void, ms: number): () => void { var t = 0; return function () { clearTimeout(t); t = window.setTimeout(fn, ms); }; }
/** At most once in ms, but never put off again and again. */
function pace(fn: () => void, ms: number): () => void { var t = 0; return function () { if (!t) t = window.setTimeout(function () { t = 0; fn(); }, ms); }; }
/** Relay ticket first, so that pictures have an address as soon as they are drawn. */
function ready(): Promise<any> { return S.token ? getTicket().catch(function () { return ""; }) : Promise.resolve(); }
var offs: (() => void)[] = [];
export function cleanup(): void { offs.forEach(function (x) { x(); }); offs = []; }

export function watch(s: Source, c: Channel, list: Channel[]): void { ask(s, c); player.open(player.channelItem(s, c, list)); }
function favText(on: boolean): void { toast(on ? L("Добавлено в избранное", "Added to favourites", "Zu Favoriten hinzugefügt") : L("Убрано из избранного", "Removed from favourites", "Aus Favoriten entfernt")); }

function groupList(groups: Group[], sel: string, pick: (id: string) => void, extra: Group[]): VList {
  var all = extra.concat(groups), now = sel, wait = 0;
  var o: VList = vlist({ cls: "groups", count: all.length, row: 3.3, item: function (i) {
    var g = all[i];
    var el = f("grp" + (g.id === now ? " sel" : ""), "g-" + i, function () { set(g.id, el); }, h("grp-t", g.name));
    el._focus = function () { clearTimeout(wait); wait = window.setTimeout(function () { if (current() === el) set(g.id, el); }, 260); };
    return el;
  } });
  function set(id: string, el: FEl): void {
    if (id === now) return;
    now = id;
    var was = o.el.querySelector(".sel");
    if (was) was.classList.remove("sel");
    el.classList.add("sel");
    pick(id);
  }
  o.el.setAttribute("data-group", "g");
  var at = 0;
  all.forEach(function (g, i) { if (g.id === sel) at = i; });
  (o as any).first = at;
  return o;
}

function progress(p: Prog): FEl {
  var i = h("fill");
  i.style.width = Math.max(0, Math.min(100, (Date.now() - p.a) / (p.b - p.a) * 100)) + "%";
  return h("track", i);
}

function chRow(s: Source, c: Channel, id: string, ok: () => void): FEl {
  var b = h("ch-b", h("ch-t", c.name)), shown: Prog | null = null;
  var el = f("ch", id, ok, h("ch-n", c.num), icoArt("ch-a", pic(c.logo), c.name), b, c.arch ? icon("archive", "dim s") : null, isFav(s.id, "LIVE", c.id, c.name) ? icon("heart", "love s") : null);
  // a new programme changes two lines of the row, not the row
  el._epg = function () {
    var e = nowNext(s.id, c).now;
    if (e && shown && e.a === shown.a && e.t === shown.t) return;
    while (b.childNodes.length > 1) b.removeChild(b.lastChild!);
    shown = e;
    if (e) { b.appendChild(h("ch-e", e.t)); b.appendChild(progress(e)); }
  };
  el._epg();
  return el;
}

export function inGroup(s: Source, cat: Catalog, g: string): Channel[] {
  if (g === "*") return cat.channels;
  if (g === "fav") return cat.channels.filter(function (c) { return isFav(s.id, "LIVE", c.id, c.name); });
  return cat.channels.filter(function (c) { return c.group === g; });
}

function liveExtra(): Group[] { return [{ id: "*", name: L("Все каналы", "All channels", "Alle Kanäle") }, { id: "fav", name: L("Избранное", "Favourites", "Favoriten") }]; }

export function tvScreen(args: any, r: Route): FEl {
  cleanup();
  var s = curSource();
  if (!s) return shell("tv", L("ТВ", "Live TV", "TV"), noSource());
  var src = s, box = h("fit");
  fillIn(box, async function () {
    await ready();
    var cat = await live(src);
    loadGuide(src, cat);
    var keep = r.keep || (r.keep = { g: args.g || "*", i: 0 });
    var list = inGroup(src, cat, keep.g), sel: Channel | null = null;
    var info = h("info glass");
    var draw = function (): void {
      clear(info);
      var c = sel;
      if (!c) { info.appendChild(h("center", h("bubble", icon("tv")), h("dim", L("В этой группе нет каналов", "No channels in this group", "Keine Kanäle in dieser Gruppe")))); return; }
      var e = nowNext(src.id, c), fav = isFav(src.id, "LIVE", c.id, c.name), ch = c;
      [h("in-h", icoArt("in-a", pic(c.logo), c.name), h("", h("h2", c.name), h("dim", L("Канал ", "Channel ", "Kanal ") + c.num))),
        e.now ? h("in-now", h("in-t", e.now.t), h("dim", hm(e.now.a) + " – " + hm(e.now.b)), progress(e.now), e.now.d ? h("txt clamp", e.now.d) : null) : h("dim", L("Программы для канала нет", "No guide for this channel", "Kein Programm für diesen Kanal")),
        e.next ? h("in-next", h("accent", hm(e.next.a)), e.next.t) : null, h("grow"),
        h("row", f("btn pri", "in-play", function () { watch(src, ch, list); }, icon("play"), L("Смотреть", "Watch", "Ansehen")),
          f("btn ico" + (fav ? " sel" : ""), "in-fav", function () { favText(toggleFav(src.id, "LIVE", ch.id, ch.name)); draw(); focusFirst("in-fav"); }, icon("heart")),
          f("btn", "in-guide", function () { go("guide", { g: keep.g, id: ch.id }); }, icon(ch.arch ? "archive" : "guide"), ch.arch ? L("Программа и архив", "Guide and archive", "Programm und Archiv") : L("Программа", "Guide", "Programm")))
      ].forEach(function (k) { if (k) info.appendChild(k); });
    };
    var later = soon(function () { if (sel) ask(src, sel); if (!info.contains(current())) draw(); }, 220);
    var item = function (i: number): FEl {
      var c = list[i], el = chRow(src, c, "c-" + i, function () { watch(src, c, list); });
      el._focus = function () { sel = c; keep.i = i; later(); };
      return el;
    };
    var ch = vlist({ cls: "chs", count: list.length, row: 4.5, item: item, seen: function (a, b) { look(src, list.slice(a, b)); } });
    var g = groupList(cat.groups, keep.g, function (id) { keep.g = id; keep.i = 0; list = inGroup(src, cat, id); sel = list[0] || null; ch.set(list.length, item); draw(); }, liveExtra());
    offs.push(onEpg(pace(function () { if (player.isOpen()) return; ch.each(function (x) { x._epg!(); }); if (!info.contains(current())) draw(); }, 250)));
    var el: any = h("cols", g.el, ch.el, info);
    el._shown = function () { g.show((g as any).first); sel = list[keep.i] || null; if (list.length) ch.show(keep.i, true); else g.show((g as any).first, true); draw(); };
    return el;
  });
  return shell("tv", L("ТВ", "Live TV", "TV"), box);
}

export function guideScreen(args: any, r: Route): FEl {
  cleanup();
  var s = curSource(), title = L("Программа", "Guide", "Programm");
  if (!s) return shell("guide", title, noSource());
  var src = s, box = h("fit");
  fillIn(box, async function () {
    await ready();
    var cat = await live(src);
    loadGuide(src, cat);
    var keep = r.keep || (r.keep = { g: args.g || "*", i: 0, id: args.id });
    var list = inGroup(src, cat, keep.g);
    if (!list.length) list = cat.channels;
    if (keep.id) list.forEach(function (c, i) { if (c.id === keep.id) keep.i = i; });
    var sel = list[keep.i] || list[0], direct = !!keep.id;
    var sch = schedule(src, sel, function (c, p, now) { if (now) watch(src, c, list); else player.playArchive(src, c, p, list); });
    var side = h("progs glass", sch.el);
    var later = soon(function () { if (!side.contains(current())) sch.channel(sel); }, 260);
    var ch = vlist({ cls: "chs", count: list.length, row: 4.5, seen: function (a, b) { look(src, list.slice(a, b)); }, item: function (i) {
      var c = list[i], el = chRow(src, c, "c-" + i, function () { sel = c; sch.channel(c); sch.enter(); });
      el._focus = function () { sel = c; keep.i = i; later(); };
      return el;
    } });
    offs.push(onEpg(pace(function () { if (player.isOpen()) return; ch.each(function (x) { x._epg!(); }); sch.update(); }, 250)));
    var el: any = h("cols g2", ch.el, side);
    el._shown = function () { ch.show(keep.i, !direct); if (direct) sch.enter(); if (!current()) ch.show(keep.i, true); };
    return el;
  });
  return shell("guide", title, box);
}

function poster(v: Vod, id: string, ok: () => void, pos?: Recent | null): FEl {
  var bar = pos && pos.pos && pos.dur ? h("track", h("fill")) : null;
  if (bar) (bar.firstChild as HTMLElement).style.width = pos!.pos! / pos!.dur! * 100 + "%";
  var name = v.series ? label(v.name) : v.name;
  return f("poster", id, ok, art("po-a", pic(v.img), name), v.rating && parseFloat(v.rating) > 0 ? h("rate", v.rating.slice(0, 3)) : null, bar, h("po-t", name), h("dim small", year(v.year)));
}

export function vodScreen(series: boolean) {
  return function (args: any, r: Route): FEl {
    cleanup();
    var tab = series ? "series" : "movies", title = series ? L("Сериалы", "Series", "Serien") : L("Фильмы", "Movies", "Filme"), s = curSource();
    if (!s) return shell(tab, title, noSource());
    var src = s, box = h("fit");
    fillIn(box, async function () {
      await ready();
      if (src.type === "m3u" || src.type === "file") return empty("film", L("В этом плейлисте только каналы", "This playlist has channels only", "Diese Playlist enthält nur Kanäle"), L("Фильмы и сериалы бывают в плейлистах Xtream и Stalker.", "Movies and series come with Xtream and Stalker playlists.", "Filme und Serien gibt es bei Xtream und Stalker."), f("btn", "v-tv", function () { go("tv"); }, icon("tv"), L("Открыть каналы", "Open channels", "Kanäle öffnen")));
      var lib = await vod(src, series);
      if (lib.inFilms && !lib.groups.length) return empty("film", L("Сериалов на портале не нашлось", "No series on this portal", "Keine Serien auf diesem Portal"), L("Портал держит их среди фильмов: попробуйте поиск.", "The portal keeps them among the films: try the search.", "Das Portal führt sie unter den Filmen: nutzen Sie die Suche."), f("btn", "v-find", function () { go("search"); }, icon("search"), L("Поиск", "Search", "Suche")));
      var keep = r.keep || (r.keep = { g: lib.paged ? (lib.groups[0] || { id: "*" }).id : "*", i: 0, items: null, page: 0, more: true });
      var inG = function (): Vod[] { return keep.g === "*" ? lib.items : lib.items.filter(function (v) { return v.group === keep.g; }); };
      var items: Vod[] = lib.paged ? keep.items || [] : inG(), busy = false;
      var item = function (i: number): FEl { var v = items[i], el = poster(v, "v-" + i, function () { go("title", { v: v }); }, recentOf(src.id, "MOVIE", v.id)); el._focus = function () { keep.i = i; }; return el; };
      var note = h("note");
      var grid: VList;
      var page = function (): void {
        if (!lib.paged || busy || !keep.more) return;
        busy = true;
        var g = keep.g;
        clear(note); if (!items.length) note.appendChild(h("spin"));
        portal.vodPage(src, series, g, keep.page + 1).then(function (p) {
          busy = false;
          if (g !== keep.g) { page(); return; }
          keep.page = p.page; keep.more = p.more;
          items = keep.items = items.concat(p.items);
          clear(note);
          if (!items.length) note.appendChild(h("dim", L("Здесь пусто", "Nothing here", "Hier ist nichts")));
          grid.set(items.length);
        }, function (e) { busy = false; keep.more = false; clear(note); if (!items.length) note.appendChild(h("txt", netText(e))); });
      };
      grid = vlist({ cls: "grid", count: items.length, row: 18.6, cols: 6, item: item, onEnd: lib.paged ? page : undefined });
      var g = groupList(lib.groups, keep.g, function (id) {
        keep.g = id; keep.i = 0; keep.page = 0; keep.more = true; keep.items = null;
        items = lib.paged ? [] : inG();
        grid.set(items.length, item);
        clear(note); if (!items.length && !lib.paged) note.appendChild(h("dim", L("Здесь пусто", "Nothing here", "Hier ist nichts")));
        page();
      }, lib.inFilms ? [] : [{ id: "*", name: L("Все", "All", "Alle") }]); // "all" of a film catalogue is mostly films
      var el: any = h("cols v2", g.el, h("gridbox", grid.el, note));
      el._shown = function () { g.show((g as any).first); if (items.length) grid.show(keep.i, true); else { g.show((g as any).first, true); page(); } };
      return el;
    });
    return shell(tab, title, box);
  };
}

export function titleScreen(args: any): FEl {
  cleanup();
  var v: Vod = args.v, s = curSource() as Source, t = v.series ? "SERIES" : "MOVIE";
  var body = h("ti-b"), eps = h("eps");
  var play = function (at?: number): void { player.open({ src: s, t: "MOVIE", rid: v.id, name: v.name, url: v.url, cmd: v.cmd, img: v.img, live: false, at: at, sub: [v.year, v.genre].filter(Boolean).join(" · ") }); };
  function draw(): void {
    var had = current() && body.contains(current()) ? current()!.getAttribute("data-fid") : null;
    clear(body);
    var r = recentOf(s.id, "MOVIE", v.id), fav = isFav(s.id, t, v.id, v.name), can = !v.series && r && r.pos && r.dur && r.pos > 30 && r.pos < r.dur * 0.95;
    [h("h1", v.series ? label(v.name) : v.name), h("tags", [year(v.year), v.rating && parseFloat(v.rating) > 0 ? "★ " + v.rating.slice(0, 3) : "", v.genre].filter(Boolean).map(function (x) { return h("tag", x as string); })),
      h("txt big clamp", v.plot || L("Описания нет.", "No description.", "Keine Beschreibung.")), v.cast ? h("dim one", v.cast) : null,
      h("row", v.series ? null : f("btn pri", "t-play", function () { play(can ? undefined : 0); }, icon("play"), can ? L("Продолжить с ", "Resume at ", "Weiter ab ") + fmt(r!.pos!) : L("Смотреть", "Watch", "Ansehen")),
        can ? f("btn", "t-start", function () { play(0); }, icon("refresh"), L("Сначала", "From the start", "Von Anfang")) : null,
        f("btn ico" + (fav ? " sel" : ""), "t-fav", function () { favText(toggleFav(s.id, t, v.id, v.name)); draw(); }, icon("heart")))
    ].forEach(function (k) { if (k) body.appendChild(k); });
    if (had) focusFirst(had);
  }
  draw();
  if (v.series) {
    eps.appendChild(h("spin"));
    episodes(s, v).then(function (list) { draw(); seasons(list); }, function (e) { clear(eps); eps.appendChild(h("txt", netText(e))); });
  } else details(s, v).then(draw, function () { /* the card stays as it is */ });
  function seasons(list: Episode[]): void {
    clear(eps);
    if (!list.length) { eps.appendChild(h("dim", L("Серий пока нет", "No episodes yet", "Noch keine Folgen"))); return; }
    var nums: number[] = [];
    list.forEach(function (e) { if (nums.indexOf(e.season) < 0) nums.push(e.season); });
    var last = S.recent.filter(function (r) { return r.src === s.id && r.t === "SERIES" && list.some(function (e) { return e.id === r.rid; }); })[0];
    var cur = nums[0];
    list.forEach(function (e) { if (last && e.id === last.rid) cur = e.season; });
    var row = h("chips"), out = h("ep-list");
    var show = function (): void {
      clear(row); clear(out);
      if (nums.length > 1) nums.forEach(function (n) { row.appendChild(f("chip" + (n === cur ? " sel" : ""), "sn-" + n, function () { cur = n; show(); focusFirst("sn-" + n); }, L("Сезон ", "Season ", "Staffel ") + n)); });
      list.filter(function (e) { return e.season === cur; }).forEach(function (e) {
        var r = recentOf(s.id, "SERIES", e.id), seen = !!r && !!r.pos && !!r.dur && r.pos > r.dur * 0.9;
        var bar = r && r.pos && r.dur ? h("track", h("fill")) : null;
        if (bar) (bar.firstChild as HTMLElement).style.width = r!.pos! / r!.dur! * 100 + "%";
        out.appendChild(f("line glass" + (last && last.rid === e.id ? " sel" : ""), "e-" + e.id, function () {
          player.open({ src: s, t: "SERIES", rid: e.id, name: label(v.name) + " · " + player.epName(e), url: e.url, cmd: e.cmd, ep: e.ep, img: v.img, live: false, eps: list });
        }, h("ep-n", String(e.num)), h("line-b", h("line-t", e.name || L("Серия ", "Episode ", "Folge ") + e.num), e.plot ? h("dim one", e.plot) : null, bar), icon(seen ? "check" : "play", "accent s")));
      });
    };
    show();
    eps.appendChild(row); eps.appendChild(out);
    var c = current();
    if (!c || c.getAttribute("data-fid") === "t-fav") focusFirst(last ? "e-" + last.rid : "e-" + list.filter(function (e) { return e.season === cur; })[0].id);
  }
  return shell(v.series ? "series" : "movies", "", h("sy ti" + (v.series ? " sr" : ""), h("ti-top", art("ti-a", pic(v.img), v.series ? label(v.name) : v.name), body), eps));
}

function openRecent(r: Recent): void {
  var s = mySources().filter(function (x) { return x.id === r.src; })[0];
  if (!s) { toast(L("Этого плейлиста уже нет", "This playlist is gone", "Diese Playlist gibt es nicht mehr")); return; }
  if (r.t === "LIVE") { byName(s, r.rid, r.name); return; }
  if (s.type === "stalker" && !r.cmd) { toast(L("Откройте фильм из каталога", "Open it from the catalogue", "Bitte aus dem Katalog öffnen")); return; }
  var play = function (rid: string, cmd?: string): void { player.open({ src: s, t: r.t as any, rid: rid, name: r.name, url: r.url, cmd: cmd, ep: r.ep, img: r.img, live: false }); };
  var media = /^media:([^:]+):(\d+):(.*)$/.exec(r.cmd || "");
  if (s.type !== "stalker" || !media) { play(r.rid, r.cmd); return; }
  // the portal may have filed the show under a new number since (п.447): find it by its title
  var show = r.name.split(" · ")[0];
  findShow(s, show, media[1]).then(function (v) {
    if (!v || v.id === media![1]) play(r.rid, r.cmd);
    else play(v.id + ":" + media![2], "media:" + v.id + ":" + media![2] + ":" + (v.cmd || media![3]));
  }, function () { play(r.rid, r.cmd); });
}
/** A show by its stored number, else by its title without the service tags. */
async function findShow(s: Source, name: string, id?: string): Promise<Vod | undefined> {
  await vod(s, true);
  var items = (await portal.vodPage(s, true, "*", 1, label(name))).items;
  return items.filter(function (i) { return i.id === id; })[0] || items.filter(function (i) { return sameShow(i.name, name); })[0];
}
function byName(s: Source, rid: string, name: string): void {
  live(s).then(function (cat) {
    var c = cat.channels.filter(function (x) { return x.id === rid; })[0] || cat.channels.filter(function (x) { return x.name === name; })[0];
    if (c) { S.sourceId = s.id; watch(s, c, cat.channels.filter(function (x) { return x.group === c.group; })); } else toast(L("Канала больше нет в плейлисте", "The channel is no longer in the playlist", "Kanal nicht mehr in der Playlist"));
  }, function (e) { toast(netText(e)); });
}

function rowOf(title: string, kids: Kid[]): Kid { return kids.length ? h("shelf", h("h3", title), h("sx", kids)) : null; }

export function homeScreen(): FEl {
  cleanup();
  var s = curSource(), title = L("Главная", "Home", "Start");
  if (!s) return shell("home", title, noSource());
  var src = s, box = h("fit");
  fillIn(box, async function () {
    await ready();
    var cat = await live(src);
    loadGuide(src, cat);
    var ids: { [k: string]: Channel } = {};
    cat.channels.forEach(function (c) { ids[c.id] = c; });
    var lastR = S.recent.filter(function (r) { return r.t === "LIVE" && r.src === src.id && ids[r.rid]; })[0];
    var c = lastR ? ids[lastR.rid] : cat.channels[0];
    var same = cat.channels.filter(function (x) { return x.group === c.group; });
    ask(src, c);
    var hero = h("hero glass");
    var draw = function (): void {
      var had = current() && hero.contains(current()) ? current()!.getAttribute("data-fid") : null, e = nowNext(src.id, c);
      clear(hero);
      [icoArt("he-a", pic(c.logo), c.name), h("he-b", h("accent", lastR ? L("Вы смотрели", "You were watching", "Zuletzt gesehen") : L("Начните с этого", "Start with this", "Los geht's")), h("h1", c.name),
        e.now ? h("he-n", e.now.t) : null, e.now ? progress(e.now) : null,
        h("row", f("btn pri", "h-play", function () { watch(src, c, same); }, icon("play"), L("Смотреть", "Watch", "Ansehen")), f("btn", "h-tv", function () { go("tv"); }, icon("tv"), L("Все каналы", "All channels", "Alle Kanäle"))))
      ].forEach(function (k) { hero.appendChild(k); });
      hero.querySelector('[data-fid="h-play"]')!.setAttribute("data-first", "1");
      if (had) focusFirst(had);
    };
    draw();
    offs.push(onEpg(pace(draw, 300)));
    var cont = S.recent.filter(function (r) { return mySources().some(function (x) { return x.id === r.src; }) && !(r.t === "LIVE" && r === lastR) && !(r.pos && r.dur && r.pos > r.dur * 0.95); }).slice(0, 14);
    var favs = cat.channels.filter(function (x) { return isFav(src.id, "LIVE", x.id, x.name); }).slice(0, 30);
    var tile = function (ch: Channel, i: number, p: string, list: Channel[]): FEl {
      var e = nowNext(src.id, ch).now;
      return f("tile glass", p + i, function () { watch(src, ch, list); }, icoArt("tl-a", pic(ch.logo), ch.name), h("tl-t", ch.name), h("dim small one", e ? e.t : ""));
    };
    return h("sy home", hero,
      rowOf(L("Продолжить просмотр", "Continue watching", "Weiterschauen"), cont.map(function (r, i) {
        var bar = r.pos && r.dur ? h("track", h("fill")) : null;
        if (bar) (bar.firstChild as HTMLElement).style.width = r.pos! / r.dur! * 100 + "%";
        var name = r.t === "SERIES" ? label(r.name) : r.name;
        return f("tile glass", "r-" + i, function () { openRecent(r); }, (r.t === "LIVE" ? icoArt : art)("tl-a", pic(r.img), name), h("tl-t", name), bar || h("dim small", r.t === "LIVE" ? L("Канал", "Channel", "Kanal") : ""));
      })),
      rowOf(L("Избранные каналы", "Favourite channels", "Lieblingskanäle"), favs.map(function (x, i) { return tile(x, i, "f-", favs); })),
      rowOf(L("Группы", "Groups", "Gruppen"), cat.groups.slice(0, 24).map(function (g, i) { return f("gtile glass a" + i % 6, "gr-" + i, function () { go("tv", { g: g.id }); }, h("", g.name)); })),
      rowOf(same.length > 1 ? (cat.groups.filter(function (g) { return g.id === c.group; })[0] || { name: L("Каналы", "Channels", "Kanäle") }).name : "", same.length > 1 ? same.slice(0, 20).map(function (x, i) { return tile(x, i, "s-", same); }) : []));
  });
  return shell("home", title, box);
}

export function favScreen(): FEl {
  cleanup();
  var title = L("Избранное", "Favourites", "Favoriten"), seen: { [k: string]: boolean } = {};
  var srcs: { [k: string]: Source } = {};
  mySources().forEach(function (s) { srcs[s.id] = s; });
  var list = S.favs.filter(function (x) { var k = x.src + x.t + x.name; if (seen[k] || !srcs[x.src] || (x.pid && x.pid !== S.profileId)) return false; return seen[k] = true; });
  if (!list.length) return shell("favs", title, empty("heart", L("Здесь будет избранное", "Your favourites will be here", "Hier erscheinen Favoriten"), L("Нажмите на сердце у канала или фильма.", "Press the heart on a channel or a movie.", "Tippen Sie auf das Herz bei einem Kanal oder Film."), f("btn pri", "fv-tv", function () { go("tv"); }, icon("tv"), L("Открыть каналы", "Open channels", "Kanäle öffnen"))));
  var open = function (x: Fav): void {
    var s = srcs[x.src];
    if (x.t === "LIVE") { byName(s, x.rid, x.name); return; }
    vod(s, x.t === "SERIES").then(async function (lib) {
      var v: Vod | undefined = lib.items.filter(function (i) { return i.id === x.rid || i.name === x.name; })[0];
      if (!v && lib.paged) v = x.t === "SERIES" ? await findShow(s, x.name, x.rid) : (await portal.vodPage(s, false, "*", 1, x.name)).items.filter(function (i) { return i.id === x.rid || i.name === x.name; })[0];
      if (v) { S.sourceId = s.id; go("title", { v: v }); } else toast(L("Больше нет в каталоге", "No longer in the catalogue", "Nicht mehr im Katalog"));
    })["catch"](function (e) { toast(netText(e)); });
  };
  var part = function (t: string, name: string): Kid {
    var l = list.filter(function (x) { return x.t === t; });
    return l.length ? [h("h3", name), h("fav-g", l.map(function (x, i) { return f("line glass", t + i, function () { open(x); }, (x.t === "LIVE" ? icoArt : art)("ch-a", "", x.t === "SERIES" ? label(x.name) : x.name), h("line-b", h("line-t", x.t === "SERIES" ? label(x.name) : x.name), h("dim small", srcs[x.src].name)), icon("next", "dim s")); }))] : null;
  };
  return shell("favs", title, h("sy", part("LIVE", L("Каналы", "Channels", "Kanäle")), part("MOVIE", L("Фильмы", "Movies", "Filme")), part("SERIES", L("Сериалы", "Series", "Serien"))));
}

export function searchScreen(args: any, r: Route): FEl {
  cleanup();
  var s = curSource(), title = L("Поиск", "Search", "Suche");
  if (!s) return shell("search", title, noSource());
  var src = s, out = h("results"), turn = 0;
  var fl = field("q", L("Что найти", "Search for", "Suchen nach"), L("Название канала, фильма или сериала", "Channel, movie or series", "Kanal, Film oder Serie"), (r.keep && r.keep.q) || "");
  var hint = function (): void { clear(out); out.appendChild(h("center", h("bubble", icon("search")), h("dim", L("Введите хотя бы две буквы", "Type at least two letters", "Mindestens zwei Buchstaben eingeben")))); };
  var run = soon(function () { find(fl.val()); }, 300);
  function find(q: string): void {
    r.keep = { q: q };
    var my = ++turn, k = q.toLowerCase();
    if (k.length < 2) { hint(); return; }
    var has = function (x: { name: string }): boolean { return x.name.toLowerCase().indexOf(k) >= 0; };
    var lost: any = null;
    ready().then(function () { return live(src); }).then(null, function (e) { lost = e; return null; }).then(async function (cat: Catalog | null) {
      if (my !== turn) return;
      var ch = cat ? cat.channels.filter(has).slice(0, 60) : [], any = ch.length;
      clear(out);
      if (lost) out.appendChild(h("txt", netText(lost)));
      if (ch.length) add(L("Каналы", "Channels", "Kanäle"), h("fav-g", ch.map(function (c, i) { return chRow(src, c, "qc-" + i, function () { watch(src, c, ch); }); })));
      if (src.type === "xtream" || src.type === "stalker" || src.id === "demo") for (var n = 0; n < 2; n++) {
        try {
          var lib = await vod(src, !!n), l = lib.paged ? (await portal.vodPage(src, !!n, "*", 1, q)).items : lib.items.filter(has).slice(0, 40);
          if (my !== turn) return;
          any += l.length;
          if (l.length) add(n ? L("Сериалы", "Series", "Serien") : L("Фильмы", "Movies", "Filme"), h("sx", l.map(function (v, i) { return poster(v, "q" + n + "-" + i, function () { go("title", { v: v }); }); })));
        } catch (e) { /* that part of the catalogue is unavailable */ }
      }
      if (!any && my === turn) out.appendChild(h("center", h("bubble", icon("search")), h("dim", L("Ничего не нашлось", "Nothing found", "Nichts gefunden"))));
    });
  }
  function add(t: string, k: FEl): void { out.appendChild(h("h3", t)); out.appendChild(k); }
  fl.input.addEventListener("input", run);
  if (useKeys()) fl.el._ok = function () { keyboard(title, fl.input.value, false, function (v) { fl.input.value = v; find(v); }, undefined, "абв"); };
  fl.el.setAttribute("data-first", "1");
  if (fl.val()) setTimeout(function () { find(fl.val()); }, 0); else hint();
  return shell("search", title, h("sy", fl.el, out));
}
