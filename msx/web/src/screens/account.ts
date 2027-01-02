import { S, save, signOut, curSource } from "../app/state";
import { L } from "../app/i18n";
import { config } from "../app/config";
import { h, f, FEl, clear } from "../ui/dom";
import { icon } from "../ui/icons";
import { field, toast } from "../ui/layers";
import { login, startPairing, pollPairing, Pairing, logout } from "../account/account";
import { errorText } from "../account/api";
import { go, reset, loading } from "./shell";
import { forgetAll } from "../data/catalog";
import { dbClear } from "../data/db";
import { forgetGuide } from "../data/epg";
import qrcode from "qrcode-generator";

var timer = 0, turn = 0;
export function back(): void { turn++; clearTimeout(timer); }

export function qr(text: string): FEl {
  var q = qrcode(0, "M");
  q.addData(text);
  q.make();
  var el = h("qr");
  el.innerHTML = q.createSvgTag({ cellSize: 4, margin: 8, scalable: true });
  return el;
}

export function afterLogin(): void {
  back();
  forgetAll();
  if (S.profiles.length > 1 && !S.profileId) reset("who"); else reset("home");
}

export function linkScreen(args: any): FEl {
  back();
  var my = turn, box = h("pair"), err = h("err");
  function fresh(): void {
    clear(box);
    box.appendChild(loading());
    startPairing().then(function (p) {
      if (my !== turn) return;
      clear(box);
      box.appendChild(h("", qr(p.url), h("code", p.code)));
      wait(p);
    }, function (e) {
      if (my !== turn) return;
      clear(box);
      box.appendChild(h("center", h("txt", errorText(e)), f("btn", "qr-again", fresh, icon("refresh"), L("Повторить", "Try again", "Erneut"))));
    });
  }
  function wait(p: Pairing): void {
    timer = window.setTimeout(function () {
      if (my !== turn) return;
      if (Date.now() > p.until) { fresh(); return; }
      pollPairing(p).then(function (s) {
        if (my !== turn) return;
        if (s === "ok") { toast(L("Вы вошли", "Signed in", "Angemeldet")); afterLogin(); } else if (s === "expired") fresh(); else wait(p);
      }, function (e) { if (my !== turn) return; if (S.token) { toast(errorText(e)); afterLogin(); } else wait(p); });
    }, 3000);
  }
  var go2 = f("btn pri wide", "in-go", function () {
    if (!user.val() || !pass.input.value) { err.textContent = L("Введите логин и пароль.", "Enter login and password.", "Login und Passwort eingeben."); return; }
    err.textContent = "";
    go2.classList.add("busy");
    login(user.val(), pass.input.value).then(function () { afterLogin(); }, function (e) {
      go2.classList.remove("busy");
      if (S.token) { afterLogin(); return; }
      err.textContent = errorText(e);
    });
  }, L("Войти", "Sign in", "Anmelden"));
  var user = field("in-user", L("Логин", "Login", "Login"), "", "");
  var pass = field("in-pass", L("Пароль", "Password", "Passwort"), "", "", true);
  pass.input.addEventListener("keydown", function (e) { if (e.keyCode === 13) { e.stopPropagation(); go2._ok!(); } });
  user.el.setAttribute("data-first", "1");
  setTimeout(fresh, 0);
  return h("solo",
    h("brand", logo(), h("", h("brand-t", "YAi", h("thin", "Player")), h("dim", L("Современный IPTV-плеер для Android TV, смартфонов и Smart TV", "A modern IPTV player for Android TV, phones and Smart TV", "Moderner IPTV-Player für Android TV, Smartphones und Smart TV")))),
    h("two",
      h("card glass", h("h2", L("Вход с телефона", "Sign in with your phone", "Mit dem Telefon anmelden")), h("txt", L("Наведите камеру на код и подтвердите вход.", "Point the camera at the code and confirm.", "Kamera auf den Code richten und bestätigen.")), box),
      h("card glass main", h("h2", L("Логин и пароль", "Login and password", "Login und Passwort")), h("txt", config.widget
        ? L("Тот же, что на сайте и в приложении, или отдельный логин для ТВ из личного кабинета.", "The same as on the website and in the app, or the separate TV login from your account.", "Derselbe wie auf der Website und in der App oder der separate TV-Login aus Ihrem Konto.")
        : L("Логин для ТВ создаётся на сайте, в личном кабинете.", "Create the TV login on the website, in your account.", "Den TV-Login erstellen Sie auf der Website in Ihrem Konto.")), user.el, pass.el, err, go2,
        f("btn wide", "in-skip", function () { back(); S.welcomed = true; save(); if (args.first) reset("home"); else go("home"); }, L("Продолжить без аккаунта", "Continue without an account", "Ohne Konto fortfahren")))));
}
function logo(): HTMLElement { var i = document.createElement("img"); i.src = config.base + "msx-logo.png"; i.alt = ""; return i; }

export function whoScreen(): FEl {
  return h("solo mid", h("h1", L("Кто смотрит?", "Who is watching?", "Wer schaut?")), h("who main", S.profiles.map(function (p, i) {
    return f("person" + (p.id === S.profileId ? " sel" : ""), "pf-" + i, function () { S.profileId = p.id; S.sourceId = null; save(); reset("home"); var s = curSource(); if (s) toast(L("Плейлист: ", "Playlist: ", "Playlist: ", "Плейлист: ") + s.name); }, h("face a" + i % 6, p.name.slice(0, 1).toUpperCase()), h("person-t", p.name));
  })));
}

export function leaveAccount(): void {
  logout().then(function () {
    signOut();
    forgetAll(); forgetGuide(); dbClear();
    reset("link", { first: true });
  });
}
