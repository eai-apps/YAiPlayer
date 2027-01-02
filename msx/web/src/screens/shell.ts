import { config } from "../app/config";
import { S, curSource, mySources, save, Source, subProfile } from "../app/state";
import { L } from "../app/i18n";
import { h, f, FEl, clear, hm, Kid } from "../ui/dom";
import { icon } from "../ui/icons";
import { focusFirst, current } from "../ui/nav";
import { menu, closeAll, toast } from "../ui/layers";
import { netText } from "../data/net";
import { back as sessionBack } from "./account";
import { sync } from "../account/account";
import { refresh } from "./settings";
import { errorText } from "../account/api";

export interface Route { name: string; args?: any; focus?: string; keep?: any }
export type Screen = (args: any, r: Route) => FEl;

var root: HTMLElement, host: FEl | null = null, screens: { [k: string]: Screen } = {}, stack: Route[] = [], clock: FEl | null = null;
export function initShell(r: HTMLElement, s: { [k: string]: Screen }): void {
  root = r; screens = s;
  setInterval(function () { if (clock) clock.textContent = hm(Date.now()); }, 5000);
}
export function route(): Route { return stack[stack.length - 1]; }

var TABS = ["home", "tv", "guide", "movies", "series", "radio", "favs", "search", "settings"];

function paint(): void {
  var r = route();
  closeAll();
  if (host && host.parentNode) root.removeChild(host);
  clock = null;
  host = screens[r.name](r.args || {}, r);
  host.classList.add("layer");
  root.insertBefore(host, root.firstChild);
  try { history.replaceState(null, "", "#/" + r.name); } catch (e) { /* old webview */ }
  focusFirst(r.focus);
}
function leave(): void { var c = current(), r = route(); if (r && c) r.focus = c.getAttribute("data-fid") || ""; }

export function mark(): void { leave(); }
export function paintAgain(): void { paint(); }

export function go(name: string, args?: any): void {
  leave();
  if (TABS.indexOf(name) >= 0) stack = name === "home" ? [] : [{ name: "home" }];
  stack.push({ name: name, args: args });
  paint();
}
export function reset(name: string, args?: any): void { stack = [{ name: name, args: args }]; paint(); }
export function repaint(): void { leave(); paint(); }
export function canGoBack(): boolean { return stack.length > 1; }
/** false: nothing to go back to, so the app may be closed. */
export function goBack(): boolean {
  if (route().name === "link") sessionBack();
  if (stack.length < 2) return false;
  stack.pop();
  paint();
  return true;
}

/** On the home screen: which player and version this is, and what is being watched with it. */
function about(src: Source | null): FEl {
  var me = S.profiles.filter(function (p) { return p.id === S.profileId; })[0];
  var what = !src ? "" : src.type === "stalker" ? L("Stalker-портал", "Stalker portal", "Stalker-Portal") : src.type === "xtream" ? "Xtream" : src.type === "file" ? L("Плейлист из файла", "Playlist from a file", "Playlist aus Datei") : L("Плейлист M3U", "M3U playlist", "M3U-Playlist");
  var line = [what && what + " «" + src!.name + "»", me ? (me.isMain ? L("профиль", "profile", "Profil") : L("подпрофиль", "sub-profile", "Unterprofil")) + " «" + me.name + "»" : ""].filter(Boolean).join("  ·  ");
  return h("about", h("h1", "YAiPlayer ", h("ver", config.version)), line ? h("about-l", line) : null);
}

export function shell(tab: string, title: string, body: Kid, tools?: Kid): FEl {
  var names: { [k: string]: [string, string] } = {
    home: [L("Главная", "Home", "Start"), "home"], tv: [L("ТВ", "Live TV", "TV"), "tv"], guide: [L("Программа", "Guide", "Programm"), "guide"],
    movies: [L("Фильмы", "Movies", "Filme"), "film"], series: [L("Сериалы", "Series", "Serien"), "series"], radio: [L("Радио", "Radio", "Radio", "Радіо"), "radio"], favs: [L("Избранное", "Favourites", "Favoriten"), "heart"],
    search: [L("Поиск", "Search", "Suche"), "search"], settings: [L("Настройки", "Settings", "Einstellungen"), "gear"]
  };
  var rail = h("rail glass", TABS.map(function (t) { return f("tab" + (t === tab ? " sel" : ""), "nav-" + t, function () { go(t); }, icon(names[t][1]), h("tab-t", names[t][0])); }));
  rail.setAttribute("data-group", "rail");
  // renewing the playlist is wanted often enough to have its own button above the settings
  rail.insertBefore(f("tab", "nav-refresh", refresh, icon("refresh"), h("tab-t", L("Обновить всё", "Refresh all", "Alles aktualisieren"))), rail.lastChild);
  var src = curSource(), many = mySources().length > 1;
  clock = h("clock", hm(Date.now()));
  var logo = document.createElement("img");
  logo.src = config.base + "msx-logo.png"; logo.alt = "YAiPlayer"; logo.className = "logo";
  return h("page", h("side-l", logo, rail),
    h("main", h("top", tab === "home" ? about(src) : h("h1", title), h("grow"), tools, src ? f("pill glass", "src", function () { if (many) pickSource(); else go("sources"); }, icon("list"), h("pill-t", src.name)) : null, clock), body));
}

export function pickSource(): void {
  var cur = curSource();
  menu(L("Плейлист", "Playlist", "Playlist"), mySources().map(function (s) {
    return { label: s.name, note: typeName(s) + (s.locked ? " · " + L("нужен вход по паролю", "sign in with password", "Anmeldung mit Passwort nötig") : ""), on: !!cur && s.id === cur.id, run: function () { S.sourceId = s.id; save(); if (route().name === "title" && stack.length > 1) stack.pop(); var r = route(); r.focus = "src"; r.args = {}; r.keep = null; paint(); } };
  }));
}
export function typeName(s: Source): string { return s.type === "xtream" ? "Xtream" : s.type === "stalker" ? "Stalker" : s.type === "file" ? L("Файл", "File", "Datei") : "M3U"; }

export function loading(text?: string): FEl { return h("center", h("spin"), text ? h("dim", text) : null); }
export function empty(ico: string, title: string, text: string, ...btns: Kid[]): FEl { return h("center", h("bubble", icon(ico)), h("h2", title), h("txt", text), h("row", btns)); }
export function problem(e: any, again: () => void): FEl {
  var login = !S.token && e && (e.netCode === "need_login" || e.netCode === "ticket");
  return empty("info", L("Не удалось загрузить", "Could not load", "Laden fehlgeschlagen"), netText(e),
    login ? f("btn pri", "pb-login", function () { go("link"); }, icon("user"), L("Войти", "Sign in", "Anmelden")) : null,
    f("btn" + (login ? "" : " pri"), "pb-again", again, icon("refresh"), L("Повторить", "Try again", "Erneut")));
}
export function noSource(): FEl {
  var sub = subProfile();
  if (sub) return empty("list", L("Подпрофиль пустой", "This sub-profile is empty", "Dieses Unterprofil ist leer"),
    L("Выберите для «" + sub.name + "» источник на сайте в кабинете, затем нажмите «Обновить».", "Choose a source for “" + sub.name + "” in the account on the site, then press Refresh.", "Wählen Sie im Konto auf der Website eine Quelle für „" + sub.name + "“ und drücken Sie Aktualisieren.", "Виберіть для «" + sub.name + "» джерело на сайті в кабінеті, потім натисніть «Оновити»."),
    f("btn pri", "ns-sync", function () { sync().then(function () { repaint(); }, function (e) { toast(errorText(e)); }); }, icon("refresh"), L("Обновить", "Refresh", "Aktualisieren")),
    f("btn", "ns-add", function () { go("add"); }, icon("plus"), L("Добавить на этом телевизоре", "Add on this TV", "Auf diesem Fernseher hinzufügen")));
  return empty("list", L("Добавьте плейлист", "Add a playlist", "Playlist hinzufügen"),
    L("Войдите в аккаунт YAiPlayer, и плейлисты с телефона появятся здесь сами. Или добавьте ссылку вручную.", "Sign in to YAiPlayer and the playlists from your phone appear here. Or add a link by hand.", "Melden Sie sich an, dann erscheinen Ihre Playlists hier. Oder fügen Sie einen Link hinzu."),
    S.token ? null : f("btn pri", "ns-login", function () { go("link"); }, icon("user"), L("Войти в аккаунт", "Sign in", "Anmelden")),
    f("btn" + (S.token ? " pri" : ""), "ns-add", function () { go("add"); }, icon("plus"), L("Добавить плейлист", "Add a playlist", "Playlist hinzufügen")));
}
/** Runs a task and swaps the spinner for its result, unless the person has already left. */
export function fillIn(box: FEl, task: () => Promise<Kid>): void {
  var run = function (): void {
    clear(box);
    box.appendChild(loading(L("Загружаем…", "Loading…", "Wird geladen…")));
    task().then(function (k) { if (!root.contains(box)) return; put(box, k); }, function (e) { if (root.contains(box)) put(box, problem(e, run)); });
  };
  setTimeout(run, 0);
}
function put(box: FEl, k: Kid): void {
  var had = !current() || box.contains(current()) || current()!.getAttribute("data-fid")!.indexOf("nav-") === 0;
  clear(box);
  if (k) box.appendChild(k as Node);
  var r = route();
  if (had) focusFirst(r.focus && r.focus.indexOf("nav-") !== 0 ? r.focus : null);
  var after = (k as any)._shown; if (after) after();
}
