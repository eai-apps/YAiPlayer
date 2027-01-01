// The radio section, as on Android TV: genres as coloured tiles, stations, and a player that stays below.
import { L } from "../app/i18n";
import { h, f, FEl, clear, art } from "../ui/dom";
import { icon } from "../ui/icons";
import { toast } from "../ui/layers";
import { focusFirst, current } from "../ui/nav";
import { shell, go, fillIn } from "./shell";
import { Station, stations, now, onRadio, playStation, toggleRadio } from "../player/radio";

var MIRRORS = ["https://de1.api.radio-browser.info", "https://de2.api.radio-browser.info", "https://fi1.api.radio-browser.info", "https://nl1.api.radio-browser.info", "https://at1.api.radio-browser.info"];
var FAVS = "yai.radio.favs", cache: { [k: string]: Station[] } = {};

/** id, Radio Browser tag, name, two colours of the tile. */
function genres(): [string, string, string, string, string][] {
  return [
    ["popular", "", L("Топ мира", "World top", "Welt-Top", "Топ світу"), "#06b6d4", "#8b5cf6"],
    ["trend", "", L("В тренде", "Trending", "Im Trend", "У тренді"), "#c026d3", "#06b6d4"],
    ["mine", "", L("Моя страна", "My country", "Mein Land", "Моя країна"), "#2563eb", "#14b8a6"],
    ["pop", "pop", "Pop", "#2563eb", "#14b8a6"], ["rock", "rock", "Rock", "#0f172a", "#4c1d95"], ["80s", "80s", "80s", "#1d4ed8", "#7c3aed"], ["90s", "90s", "90s", "#0f766e", "#7c3aed"],
    ["2000s", "2000s", "2000s", "#312e81", "#831843"], ["70s", "70s", "70s", "#78350f", "#854d0e"], ["dance", "dance", "Dance", "#06b6d4", "#4338ca"], ["house", "house", "House", "#4c1d95", "#0e7490"],
    ["techno", "techno", "Techno", "#171717", "#2e1065"], ["electronic", "electronic", "Electronic", "#164e63", "#4c1d95"], ["trance", "trance", "Trance", "#6d28d9", "#06b6d4"], ["hiphop", "hiphop", "Hip-Hop", "#6d28d9", "#164e63"],
    ["rnb", "rnb", "R&B", "#083344", "#581c87"], ["chanson", "chanson", L("Шансон", "Chanson", "Chanson", "Шансон"), "#451a03", "#422006"], ["jazz", "jazz", "Jazz", "#1e293b", "#155e75"],
    ["classical", "classical", L("Классика", "Classical", "Klassik", "Класика"), "#082f49", "#172554"], ["chillout", "lounge", "Chillout", "#0d9488", "#7c3aed"], ["lofi", "lofi", "Lo-Fi", "#2e1065", "#134e4a"],
    ["metal", "metal", "Metal", "#09090b", "#450a0a"], ["disco", "disco", "Disco", "#c026d3", "#06b6d4"], ["latino", "latino", "Latino", "#9a3412", "#ca8a04"], ["reggae", "reggae", "Reggae", "#6d28d9", "#b91c1c"],
    ["oldies", "oldies", L("Ретро", "Oldies", "Oldies", "Ретро"), "#854d0e", "#44403c"], ["soundtracks", "soundtrack", L("Саундтреки", "Soundtracks", "Soundtracks", "Саундтреки"), "#0f172a", "#1e1b4b"],
    ["kids", "children", L("Детское", "Kids", "Kinder", "Дитяче"), "#0ea5e9", "#22d3ee"], ["sport", "sport", L("Спорт", "Sport", "Sport", "Спорт"), "#15803d", "#115e59"], ["news", "news", L("Новости", "News", "Nachrichten", "Новини"), "#1e3a8a", "#18181b"]
  ];
}
function country(): string {
  var c = String(navigator.language || "").split("-")[1] || "";
  var l = String(navigator.language || "ru").slice(0, 2).toLowerCase();
  return c.length === 2 ? c.toUpperCase() : l === "uk" ? "UA" : l === "de" ? "DE" : l === "en" ? "GB" : "RU";
}
function query(id: string): string {
  var g = genres().filter(function (x) { return x[0] === id; })[0];
  return "/json/stations/search?hidebroken=true&reverse=true&limit=160&order=" + (id === "trend" ? "clicktrend" : "clickcount") +
    (g && g[1] ? "&tag=" + encodeURIComponent(g[1]) : "") + (id === "mine" ? "&countrycode=" + country() : "");
}
async function load(id: string): Promise<Station[]> {
  if (cache[id]) return cache[id];
  var last: any = null;
  for (var i = 0; i < MIRRORS.length; i++) {
    try {
      var r = await Promise.race([fetch(MIRRORS[i] + query(id)), new Promise<never>(function (_ok, bad) { setTimeout(function () { bad(new Error("timeout")); }, 7000); })]);
      if (!r.ok) throw new Error(String(r.status));
      return cache[id] = stations(await r.json(), location.protocol === "https:", 80);
    } catch (e) { last = e; }
  }
  throw last;
}
function favs(): Station[] { try { return JSON.parse(localStorage.getItem(FAVS) || "[]"); } catch (e) { return []; } }
function faved(s: Station): boolean { return favs().some(function (x) { return x.id === s.id; }); }
function flip(s: Station): void {
  var l = faved(s) ? favs().filter(function (x) { return x.id !== s.id; }) : [s].concat(favs()).slice(0, 60);
  try { localStorage.setItem(FAVS, JSON.stringify(l)); } catch (e) { /* private mode */ }
}

function tile(s: Station, i: number, p: string): FEl {
  var el = f("tile glass st" + (now.st && now.st.id === s.id ? " sel" : ""), p + i, function () {
    playStation(s);
    var all = document.querySelectorAll(".st.sel");
    for (var n = 0; n < all.length; n++) all[n].classList.remove("sel");
    el.classList.add("sel");
  }, art("tl-a", s.icon, s.name), h("tl-t", s.name), h("dim small one", [s.country, s.bitrate ? s.bitrate + " kbps" : ""].filter(Boolean).join(" · ")));
  return el;
}
/** What is on, with stop and the heart; redrawn when the sound changes. */
function bar(): FEl {
  var box = h("rbar");
  var draw = function (): void {
    if (!document.body.contains(box) && box.firstChild) return;
    var s = now.st, had = current() && box.contains(current()) ? current()!.getAttribute("data-fid") : null;
    clear(box);
    box.className = "rbar" + (s ? " glass" : "");
    if (!s) return;
    var st = s, on = now.state === "play" || now.state === "wait";
    [art("rb-a", st.icon, st.name),
      h("rb-t", h("rb-n", st.name), h("dim small", now.state === "play" ? L("Играет", "Playing", "Läuft", "Грає") : now.state === "wait" ? L("Соединяемся…", "Connecting…", "Verbinden…", "З’єднуємося…") : now.state === "fail" ? L("Станция не отвечает", "The station does not answer", "Sender antwortet nicht", "Станція не відповідає") : L("Остановлено", "Stopped", "Angehalten", "Зупинено"))),
      h("eq" + (now.state === "play" ? " on-air" : ""), h(""), h(""), h(""), h(""), h("")),
      f("btn pri", "rd-toggle", toggleRadio, icon(on ? "pause" : "play"), on ? L("Стоп", "Stop", "Stopp", "Стоп") : L("Слушать", "Listen", "Anhören", "Слухати")),
      f("btn ico" + (faved(st) ? " sel" : ""), "rd-fav", function () { flip(st); draw(); toast(faved(st) ? L("Добавлено в избранное", "Added to favourites", "Zu Favoriten hinzugefügt") : L("Убрано из избранного", "Removed from favourites", "Aus Favoriten entfernt")); }, icon("heart"))
    ].forEach(function (k) { box.appendChild(k); });
    if (had) focusFirst(had);
  };
  draw();
  onRadio(draw);
  return box;
}
function page(title: string, body: FEl): FEl { return shell("radio", title, h("radio", body, bar())); }

export function radioScreen(): FEl {
  var mine = favs();
  var lucky = f("btn pri", "rd-lucky", function () {
    load("popular").then(function (l) { if (l.length) playStation(l[Math.floor(Math.random() * l.length)]); }, function () { toast(L("Список станций не загрузился", "Could not load the stations", "Senderliste nicht geladen", "Список станцій не завантажився")); });
  }, icon("star"), L("Мне повезёт", "Surprise me", "Überrasch mich", "Мені пощастить"));
  var tiles = genres().map(function (g, i) {
    var el = f("genre", "gn-" + g[0], function () { go("radiog", { id: g[0] }); }, h("", g[2]));
    el.style.background = "linear-gradient(135deg," + g[3] + "," + g[4] + ")";
    if (!i) el.setAttribute("data-first", "1");
    return el;
  });
  return page(L("Радио", "Radio", "Radio", "Радіо"), h("sy",
    mine.length ? h("shelf", h("h3", L("Избранные станции", "Favourite stations", "Lieblingssender", "Обрані станції")), h("sx", mine.map(function (s, i) { return tile(s, i, "rf-"); }))) : null,
    h("row", lucky), h("genres", tiles)));
}
export function radioGenreScreen(args: any): FEl {
  var g = genres().filter(function (x) { return x[0] === args.id; })[0] || genres()[0], box = h("fit");
  fillIn(box, async function () {
    var list = await load(g[0]);
    if (!list.length) return h("center", h("dim", L("Здесь пусто", "Nothing here", "Hier ist nichts")));
    return h("sy", h("stations", list.map(function (s, i) { return tile(s, i, "st-"); })));
  });
  return page(L("Радио", "Radio", "Radio", "Радіо") + " · " + g[2], box);
}
