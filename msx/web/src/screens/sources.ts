import { S, save, Source, mySources, curSource, subProfile } from "../app/state";
import { L } from "../app/i18n";
import { h, f, FEl, Kid, clear } from "../ui/dom";
import { icon } from "../ui/icons";
import { field, Field, toast, menu, confirm } from "../ui/layers";
import { focusFirst } from "../ui/nav";
import { live, normalize, forget, fromM3u, put, Catalog, cached } from "../data/catalog";
import { forgetGuide, loadGuide } from "../data/epg";
import { reset as portalReset } from "../data/portal";
import { netText } from "../data/net";
import { platform } from "../player/external";
import { shell, go, repaint, typeName } from "./shell";

export function sourcesScreen(): FEl {
  var cur = curSource();
  var rows: Kid[] = mySources().map(function (s, i) {
    var c = cached(s.id);
    return f("line glass" + (cur && cur.id === s.id ? " sel" : ""), "sr-" + i, function () { manage(s); }, icon(s.locked ? "lock" : s.type === "file" ? "file" : "list"),
      h("line-b", h("line-t", s.name), h("dim", typeName(s) + (s.cloud ? " · " + L("из аккаунта", "from the account", "aus dem Konto") : "") + (c ? " · " + c.channels.length + " " + L("каналов", "channels", "Kanäle") : ""))), icon("next", "dim"));
  });
  return shell("settings", L("Плейлисты", "Playlists", "Playlists"), h("sy narrow", subProfile() && rows.length ? h("dim", L("В подпрофиле один источник. Сменить его можно на сайте в кабинете.", "A sub-profile holds one source. Change it in the account on the site.", "Ein Unterprofil hat eine Quelle. Ändern Sie sie im Konto auf der Website."))
    : f("btn pri", "sr-add", function () { go("add"); }, icon("plus"), L("Добавить плейлист", "Add a playlist", "Playlist hinzufügen")), h("gap"), rows));
}

function manage(s: Source): void {
  var o = [{ label: L("Смотреть", "Watch", "Ansehen"), ico: "play", run: function () { S.sourceId = s.id; save(); go("tv"); } },
    { label: L("Обновить каналы", "Refresh channels", "Kanäle aktualisieren"), ico: "refresh", run: function () {
      if (s.type === "file") { toast(L("Файл обновляется повторным добавлением", "Add the file again to update it", "Datei erneut hinzufügen, um sie zu aktualisieren")); return; }
      toast(L("Обновляем…", "Refreshing…", "Wird aktualisiert…"));
      portalReset(s.id);
      live(s, true).then(function (c) { loadGuide(s, c, true); toast(L("Каналов: ", "Channels: ", "Kanäle: ") + c.channels.length); repaint(); }, function (e) { toast(netText(e)); });
    } }];
  if (!s.cloud) o.push({ label: L("Изменить", "Edit", "Bearbeiten"), ico: "gear", run: function () { go("add", { edit: s.id }); } },
    { label: L("Удалить", "Delete", "Löschen"), ico: "trash", run: function () {
      confirm(L("Удалить плейлист?", "Delete the playlist?", "Playlist löschen?"), s.name, L("Удалить", "Delete", "Löschen"), function () {
        S.sources = S.sources.filter(function (x) { return x.id !== s.id; }); forget(s.id); forgetGuide(s.id); save(); repaint();
      });
    } });
  menu(s.name, o, s.cloud ? L("Этот плейлист из аккаунта. Изменить или удалить его можно в телефоне или на сайте.", "This playlist comes from the account. Edit it on the phone or the site.", "Diese Playlist stammt aus dem Konto. Bearbeiten Sie sie am Telefon oder auf der Website.") : undefined);
}

export function addScreen(args: any): FEl {
  var edit: Source | null = S.sources.filter(function (s) { return s.id === args.edit; })[0] || null;
  var type = edit ? edit.type : args.type || "m3u";
  var body = h("form glass"), tabs = h("tabs");
  var kinds = [["m3u", L("Ссылка M3U", "M3U link", "M3U-Link")], ["xtream", "Xtream"], ["stalker", L("Портал Stalker", "Stalker portal", "Stalker-Portal")]];
  if (platform() !== "tv") kinds.push(["file", L("Файл", "File", "Datei")]);
  function pick(): void {
    clear(tabs); clear(body);
    kinds.forEach(function (k) { if (!edit || k[0] === type) tabs.appendChild(f("chip" + (k[0] === type ? " sel" : ""), "ty-" + k[0], function () { type = k[0]; pick(); focusFirst("ty-" + type); }, k[1])); });
    form();
  }
  function form(): void {
    var e: any = edit || {}, err = h("err"), F: { [k: string]: Field } = {};
    function add(id: string, label: string, hint: string, secret?: boolean, val?: string): void {
      F[id] = field("a-" + id, label, hint, val !== undefined ? val : e[id] || "", secret);
      F[id].input.addEventListener("keydown", function (ev) { if (ev.keyCode === 13) { ev.stopPropagation(); ok._ok!(); } });
      body.appendChild(F[id].el);
    }
    var ok = f("btn pri", "a-save", function () { submit(); }, icon("check"), L("Проверить и сохранить", "Check and save", "Prüfen und speichern"));
    if (type === "file") {
      var inp = document.createElement("input");
      inp.type = "file"; inp.accept = ".m3u,.m3u8,.txt"; inp.style.display = "none";
      inp.onchange = function () {
        var file = inp.files && inp.files[0];
        if (!file) return;
        var r = new FileReader();
        r.onload = function () {
          try { store({ id: "src_" + Date.now(), type: "file", name: file!.name.replace(/\.\w+$/, ""), url: file!.name }, fromM3u(String(r.result))); }
          catch (x) { err.textContent = netText(x); }
        };
        r.readAsText(file);
      };
      body.appendChild(h("txt", L("Выберите файл .m3u или .m3u8 на этом устройстве.", "Choose an .m3u or .m3u8 file on this device.", "Wählen Sie eine .m3u- oder .m3u8-Datei auf diesem Gerät.")));
      body.appendChild(inp);
      body.appendChild(err);
      body.appendChild(f("btn pri", "a-file", function () { inp.click(); }, icon("file"), L("Выбрать файл", "Choose a file", "Datei auswählen")));
      return;
    }
    if (type === "m3u") add("url", L("Ссылка на плейлист", "Playlist link", "Playlist-Link"), "http://…/playlist.m3u8");
    if (type === "xtream") {
      add("url", L("Адрес сервера", "Server address", "Serveradresse"), "http://server.com:8080");
      add("username", L("Логин", "Login", "Login"), "");
      add("password", L("Пароль", "Password", "Passwort"), "", true);
    }
    if (type === "stalker") {
      add("url", L("Адрес портала", "Portal address", "Portaladresse"), "http://portal.com/c/");
      add("mac", L("MAC-адрес", "MAC address", "MAC-Adresse"), "00:1A:79:00:00:00", false, e.mac || "00:1A:79:");
      add("username", L("Логин, если есть", "Login, if any", "Login, falls vorhanden"), "");
      add("password", L("Пароль, если есть", "Password, if any", "Passwort, falls vorhanden"), "", true);
    }
    add("name", L("Название", "Name", "Name"), L("Мой плейлист", "My playlist", "Meine Playlist"));
    if (type === "m3u") add("epgUrl", L("Телепрограмма, если нужна своя", "Guide link, optional", "Programm-Link, optional"), "http://…/epg.xml.gz");
    body.appendChild(err);
    body.appendChild(h("row", ok, S.token ? null : f("btn", "a-login", function () { go("link"); }, icon("user"), L("Войти в аккаунт", "Sign in", "Anmelden"))));
    if (!S.token) body.appendChild(h("dim small", L("Без входа открываются только адреса, которые разрешают браузеру доступ. После входа подходят обычные плейлисты.", "Without signing in only addresses that allow browsers will open. Signed in, ordinary playlists work.", "Ohne Anmeldung öffnen nur Adressen, die Browser erlauben.")));

    function submit(): void {
      if (ok.classList.contains("busy")) return;
      var url = F.url.val();
      if (!url || !/[^\s]+\.[^\s]+|localhost|\d+:\d+/.test(url)) { err.textContent = L("Введите адрес.", "Enter the address.", "Adresse eingeben."); return; }
      if (type === "xtream" && (!F.username.val() || !F.password.val())) { err.textContent = L("Введите логин и пароль от провайдера.", "Enter the provider's login and password.", "Login und Passwort des Anbieters eingeben."); return; }
      if (type === "stalker" && !/^([0-9a-f]{2}[:-]){5}[0-9a-f]{2}$/i.test(F.mac.val())) { err.textContent = L("MAC-адрес должен быть вида 00:1A:79:12:34:56.", "The MAC address must look like 00:1A:79:12:34:56.", "MAC-Adresse im Format 00:1A:79:12:34:56."); return; }
      var s: any = { id: edit ? edit.id : "src_" + Date.now(), type: type, url: url };
      for (var k in F) if (k !== "url") s[k] = k === "password" ? F[k].input.value : F[k].val();
      s = normalize(s);
      if (!s.name) s.name = (/^https?:\/\/([^/:]+)/.exec(s.url) || [])[1] || L("Плейлист", "Playlist", "Playlist");
      err.textContent = "";
      ok.classList.add("busy");
      portalReset(s.id);
      live(s, true).then(function (c) { store(s, c); }, function (x) { ok.classList.remove("busy"); err.textContent = netText(x); });
    }
  }
  function store(s: Source, c: Catalog): void {
    if (edit) { forget(s.id); forgetGuide(s.id); }
    var home = edit ? edit.profileId : S.token ? S.profileId : null;
    if (home) s.profileId = home;
    put(s.id, c);
    S.sources = S.sources.filter(function (x) { return x.id !== s.id; }).concat([s]);
    S.sourceId = s.id;
    save();
    toast(L("Готово. Каналов: ", "Done. Channels: ", "Fertig. Kanäle: ") + c.channels.length);
    go("tv");
  }
  pick();
  return shell("settings", edit ? L("Изменить плейлист", "Edit playlist", "Playlist bearbeiten") : L("Новый плейлист", "New playlist", "Neue Playlist"), h("sy narrow", tabs, body));
}
