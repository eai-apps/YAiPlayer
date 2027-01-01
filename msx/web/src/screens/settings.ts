import { S, save, curSource } from "../app/state";
import { L, setLang, Lang } from "../app/i18n";
import { config } from "../app/config";
import { h, f, FEl } from "../ui/dom";
import { icon } from "../ui/icons";
import { menu, Opt, toast, confirm } from "../ui/layers";
import { shell, go, repaint } from "./shell";
import { leaveAccount } from "./account";
import { engineList, engineName, aspectName } from "../player/player";
import { externals } from "../player/external";
import { forgetAll, live, put } from "../data/catalog";
import { reset as portalReset } from "../data/portal";
import { forgetGuide, forgetAsked, loadGuide } from "../data/epg";
import { dbClear } from "../data/db";
import { sync } from "../account/account";
import { errorText } from "../account/api";
import { netText } from "../data/net";
import { detectPlatform } from "../platform/detect";
import { applyLook } from "../app/look";

function choose<T>(title: string, now: T, list: [T, string, string?][], set: (v: T) => void, text?: string): void {
  menu(title, list.map(function (x): Opt { return { label: x[1], note: x[2], on: x[0] === now, run: function () { set(x[0]); save(); repaint(); } }; }), text);
}

export function settingsScreen(): FEl {
  var s = S.settings;
  function card(id: string, ic: string, title: string, val: string, run: () => void): FEl {
    return f("set glass", id, run, h("bubble sm", icon(ic)), h("set-b", h("set-t", title), h("set-v", val)));
  }
  var ext = externals(), who = S.profiles.filter(function (p) { return p.id === S.profileId; })[0];
  var auto = L("Авто", "Auto", "Auto");
  return shell("settings", L("Настройки", "Settings", "Einstellungen"), h("sy", h("sets",
    S.token ? card("s-acc", "user", L("Аккаунт", "Account", "Konto"), (S.login || "") + (who ? " · " + who.name : ""), account)
      : card("s-acc", "user", L("Аккаунт", "Account", "Konto"), L("Войти", "Sign in", "Anmelden"), function () { go("link"); }),
    card("s-src", "list", L("Плейлисты", "Playlists", "Playlists"), L("Добавить, изменить, обновить", "Add, edit, refresh", "Hinzufügen, bearbeiten"), function () { go("sources"); }),
    card("s-play", "engine", L("Плеер", "Player", "Player"), engineName(s.player), function () {
      choose(L("Плеер", "Player", "Player"), s.player, engineList().map(function (x): [string, string, string] { return [x.id, x.name, x.note]; }), function (v) { s.player = v; });
    }),
    card("s-ext", "out", L("Внешний плеер", "External player", "Externer Player"), ext.length ? (ext.filter(function (x) { return x.id === s.external; })[0] || { name: "MPV, VLC, ExoPlayer" }).name : L("Здесь недоступен", "Not available here", "Hier nicht verfügbar"), function () {
      if (!ext.length) { toast(L("Телевизор не умеет передавать видео другим программам", "This TV cannot hand video to other apps", "Dieser TV kann kein Video an andere Apps übergeben")); return; }
      choose(L("Внешний плеер", "External player", "Externer Player"), s.external, ext.map(function (x): [string, string, string] { return [x.id, x.name, x.note]; }), function (v) { s.external = v; },
        L("Открыть в нём можно кнопкой со стрелкой во время просмотра.", "Use the arrow button while watching to open it.", "Öffnen Sie ihn während der Wiedergabe mit der Pfeiltaste."));
    }),
    card("s-live", "tv", L("Формат эфира Xtream", "Xtream live format", "Xtream Live-Format"), s.liveFormat === "auto" ? auto : s.liveFormat === "ts" ? "MPEG-TS" : "HLS (m3u8)", function () {
      choose<typeof s.liveFormat>(L("Формат эфира Xtream", "Xtream live format", "Xtream Live-Format"), s.liveFormat, [["auto", auto], ["ts", "MPEG-TS"], ["m3u8", "HLS (m3u8)"]], function (v) { s.liveFormat = v; });
    }),
    card("s-buf", "quality", L("Запас видео", "Buffer", "Puffer"), s.buffer + L(" секунд", " seconds", " Sekunden"), function () {
      choose(L("Запас видео", "Buffer", "Puffer"), s.buffer, [10, 20, 40, 60].map(function (n): [number, string] { return [n, n + L(" секунд", " seconds", " Sekunden")]; }), function (v) { s.buffer = v; }, L("Больше запас, меньше остановок при слабом интернете. Действует в HLS.js.", "A larger buffer means fewer stops on slow internet. Applies to HLS.js.", "Größerer Puffer, weniger Unterbrechungen. Gilt für HLS.js."));
    }),
    card("s-asp", "size", L("Формат кадра", "Picture size", "Bildformat"), aspectName(s.aspect), function () {
      choose(L("Формат кадра", "Picture size", "Bildformat"), s.aspect, (["contain", "cover", "fill"] as ("contain" | "cover" | "fill")[]).map(function (a): ["contain" | "cover" | "fill", string] { return [a, aspectName(a)]; }), function (v) { s.aspect = v; });
    }),
    card("s-sub", "subs", L("Размер субтитров", "Subtitle size", "Untertitelgröße"), s.subSize + "%", function () {
      choose(L("Размер субтитров", "Subtitle size", "Untertitelgröße"), s.subSize, [80, 100, 130, 160].map(function (n): [number, string] { return [n, n + "%"]; }), function (v) { s.subSize = v; applyLook(); });
    }),
    card("s-tz", "guide", L("Сдвиг программы", "Guide shift", "Programmversatz"), (s.tzShift > 0 ? "+" : "") + s.tzShift / 60 + L(" ч", " h", " Std."), function () {
      choose(L("Сдвиг программы", "Guide shift", "Programmversatz"), s.tzShift, [-180, -120, -60, 0, 60, 120, 180].map(function (n): [number, string] { return [n, (n > 0 ? "+" : "") + n / 60 + L(" ч", " h", " Std.")]; }), function (v) { s.tzShift = v; });
    }),
    card("s-back", "archive", L("Программа назад", "Guide behind", "Programm zurück"), s.guideBack + L(" дн.", " days", " Tage"), function () {
      choose(L("Программа назад", "Guide behind", "Programm zurück"), s.guideBack, [1, 3, 7, 14].map(function (n): [number, string] { return [n, n + L(" дн.", " days", " Tage")]; }), function (v) { s.guideBack = v; forgetAsked(); }, L("Если у канала архив длиннее, программа покажется на весь архив.", "A channel with a longer archive shows its guide for the whole archive.", "Bei längerem Archiv wird das ganze Archiv gezeigt."));
    }),
    card("s-ahead", "guide", L("Программа вперёд", "Guide ahead", "Programm voraus"), s.guideAhead + L(" дн.", " days", " Tage"), function () {
      choose(L("Программа вперёд", "Guide ahead", "Programm voraus"), s.guideAhead, [1, 3, 7, 14].map(function (n): [number, string] { return [n, n + L(" дн.", " days", " Tage")]; }), function (v) { s.guideAhead = v; forgetAsked(); }, L("Показывается столько, сколько отдаёт провайдер.", "Shown as far as the provider gives it.", "So weit, wie der Anbieter es liefert."));
    }),
    card("s-size", "search", L("Размер текста и кнопок", "Text and button size", "Text- und Tastengröße"), s.scale + "%", function () {
      choose(L("Размер текста и кнопок", "Text and button size", "Text- und Tastengröße"), s.scale, [85, 100, 115].map(function (n): [number, string] { return [n, n + "%"]; }), function (v) { s.scale = v; applyLook(); });
    }),
    card("s-fx", "star", L("Эффект стекла", "Glass effect", "Glaseffekt"), s.effects === "auto" ? auto : s.effects === "full" ? L("Полный", "Full", "Voll") : L("Лёгкий", "Light", "Leicht"), function () {
      choose<typeof s.effects>(L("Эффект стекла", "Glass effect", "Glaseffekt"), s.effects, [["auto", auto], ["full", L("Полный", "Full", "Voll")], ["lite", L("Лёгкий", "Light", "Leicht"), L("для слабых телевизоров", "for slow TVs", "für langsame Fernseher")]], function (v) { s.effects = v; applyLook(); });
    }),
    card("s-lang", "info", L("Язык", "Language", "Sprache"), ({ auto: L("Как на телевизоре", "Same as the TV", "Wie am Fernseher", "Як на телевізорі"), ru: "Русский", uk: "Українська", en: "English", de: "Deutsch" })[s.lang], function () {
      choose<Lang | "auto">(L("Язык", "Language", "Sprache"), s.lang, [["auto", L("Как на телевизоре", "Same as the TV", "Wie am Fernseher", "Як на телевізорі")], ["ru", "Русский"], ["uk", "Українська"], ["en", "English"], ["de", "Deutsch"]], function (v) { s.lang = v; s.langSet = v !== "auto"; setLang(v); });
    }),
    card("s-ref", "refresh", L("Обновить всё", "Refresh everything", "Alles aktualisieren"), L("Каналы, фильмы, программа", "Channels, movies, guide", "Kanäle, Filme, Programm"), refresh),
    card("s-diag", "phone", L("Проверка устройства", "Device check", "Geräteprüfung"), L("Что умеет этот экран", "What this screen can do", "Was dieser Bildschirm kann"), function () { go("diag"); }),
    card("s-about", "info", L("О приложении", "About", "Über"), "YAiPlayer MSX " + config.version, function () { toast("YAiPlayer MSX " + config.version + (config.buildDate ? " · " + config.buildDate.slice(0, 10) : "")); }))));
}

function account(): void {
  var o: Opt[] = [{ label: L("Обновить из аккаунта", "Sync now", "Jetzt synchronisieren"), ico: "refresh", run: function () { sync().then(function () { toast(L("Обновлено", "Updated", "Aktualisiert")); repaint(); }, function (e) { toast(errorText(e)); }); } }];
  if (S.profiles.length > 1) o.push({ label: L("Сменить профиль", "Switch profile", "Profil wechseln"), ico: "user", run: function () { go("who"); } });
  o.push({ label: L("Выйти из аккаунта", "Sign out", "Abmelden"), ico: "out", run: function () {
    confirm(L("Выйти из аккаунта?", "Sign out?", "Abmelden?"), L("Плейлисты из аккаунта исчезнут с этого экрана. В самом аккаунте всё останется.", "Account playlists disappear from this screen. The account itself stays intact.", "Playlists aus dem Konto verschwinden hier. Das Konto bleibt erhalten."), L("Выйти", "Sign out", "Abmelden"), leaveAccount);
  } });
  menu(S.login || L("Аккаунт", "Account", "Konto"), o, L("Избранное и плейлисты, добавленные здесь, пока остаются только на этом экране.", "Favourites and playlists added here stay on this screen for now.", "Hier hinzugefügte Favoriten und Playlists bleiben vorerst auf diesem Bildschirm."));
}

/** Everything anew: the account, then the channels of the playlist in use. */
var renewing = false;
export function refresh(): void {
  if (renewing) return;
  renewing = true;
  toast(L("Обновляем…", "Refreshing…", "Wird aktualisiert…"));
  var done = function (): void { renewing = false; };
  (S.token ? sync().then(undefined, function () { /* the playlist is still renewed */ }) : Promise.resolve()).then(function (): any {
    var src = curSource();
    if (!src) return;
    if (src.type === "file") { toast(L("Файл обновляется повторным добавлением", "Add the file again to update it", "Datei erneut hinzufügen")); return; }
    var s = src;
    portalReset(s.id);
    // the other lists are dropped only after the new channels have arrived
    return live(s, true).then(function (c) {
      return dbClear().then(function () { forgetAll(); forgetGuide(); put(s.id, c); loadGuide(s, c, true); toast(L("Каналов: ", "Channels: ", "Kanäle: ") + c.channels.length); repaint(); });
    });
  }).then(done, function (e) { done(); toast(netText(e)); });
}

export function diagScreen(): FEl {
  var p = detectPlatform(), v = document.createElement("video");
  var ms = (window as any).MediaSource;
  function sup(t: string): string { return (v.canPlayType(t) || (ms && ms.isTypeSupported && ms.isTypeSupported(t))) ? L("да", "yes", "ja") : L("нет", "no", "nein"); }
  var rows: [string, string][] = [
    [L("Устройство", "Device", "Gerät"), p.name + (p.chromium ? " · Chromium " + p.chromium : "")], [L("Экран", "Screen", "Bildschirm"), window.innerWidth + " × " + window.innerHeight],
    ["H.264", sup('video/mp4; codecs="avc1.640028"')], ["HEVC / H.265", sup('video/mp4; codecs="hvc1.1.6.L120.90"')], ["AV1", sup('video/mp4; codecs="av01.0.05M.08"')],
    ["AAC", sup('audio/mp4; codecs="mp4a.40.2"')], ["AC3", sup('audio/mp4; codecs="ac-3"')], ["E-AC3", sup('audio/mp4; codecs="ec-3"')],
    ["HLS " + L("встроенный", "built in", "integriert"), sup("application/vnd.apple.mpegurl")], ["MSE", ms ? L("да", "yes", "ja") : L("нет", "no", "nein")],
    ["Samsung AVPlay", (window as any).webapis && (window as any).webapis.avplay ? L("да", "yes", "ja") : L("нет", "no", "nein")]
  ];
  var key = h("line-t accent", L("Нажмите любую кнопку", "Press any key", "Beliebige Taste drücken"));
  key.id = "lastkey";
  return shell("settings", L("Проверка устройства", "Device check", "Geräteprüfung"), h("sy narrow", h("form glass",
    rows.map(function (r) { return h("kv", h("dim", r[0]), h("", r[1])); }), h("kv", h("dim", L("Код кнопки пульта", "Remote key code", "Code der Fernbedienung")), key))));
}
