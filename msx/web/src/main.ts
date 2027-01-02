import "./app/polyfills";
import "./styles/app.css";
import { S, load, save } from "./app/state";
import { setLang, L } from "./app/i18n";
import { applyBuildInfo, isDemo, config } from "./app/config";
import { applyLook } from "./app/look";
import { mapKey } from "./input/keymap";
import { touched } from "./ui/dom";
import { registerTizenKeys } from "./platform/keys-tizen";
import { exitToHost } from "./platform/exit";
import { initNav, move, press, focus, hit, current } from "./ui/nav";
import { initLayers, closeTop, hasDialog, typeInto, confirm } from "./ui/layers";
import { initShell, go, goBack, canGoBack, reset, repaint, mark, paintAgain, route } from "./screens/shell";
import { linkScreen, whoScreen } from "./screens/account";
import { sourcesScreen, addScreen } from "./screens/sources";
import { tvScreen, guideScreen, vodScreen, titleScreen, homeScreen, favScreen, searchScreen } from "./screens/watch";
import { settingsScreen, diagScreen } from "./screens/settings";
import * as player from "./player/player";
import { radioScreen, radioGenreScreen } from "./screens/radio";
import { radioOn, toggleRadio, stopRadio, now as radioNow } from "./player/radio";
import { touchBack } from "./ui/touch-back";
import { script, isTv } from "./player/engines";
import { sync, AccountApiError } from "./account/account";
import { wakeGateway } from "./data/net";
import { signOut } from "./app/state";
import { blocked, showNote } from "./platform/gate";
import { warm } from "./app/parts";

var root = document.getElementById("app") as HTMLElement, lastMove = 0;

if (blocked()) showNote(root, location.host);
else start();

function start(): void {
  load();
  try { localStorage.removeItem("yai.tv.state"); } catch (e) { /* private mode */ }
  if (isDemo()) { S.sources = [{ id: "demo", type: "xtream", name: "Демо", url: "" }]; S.welcomed = true; }
  setLang(S.settings.lang);
  applyLook();
  initNav(root);
  initLayers(root);
  player.initPlayer(root, mark, function () { paintAgain(); });
  initShell(root, {
    link: linkScreen, who: whoScreen, home: homeScreen, tv: tvScreen, guide: guideScreen, movies: vodScreen(false), series: vodScreen(true), title: titleScreen,
    radio: radioScreen, radiog: radioGenreScreen, favs: favScreen, search: searchScreen, settings: settingsScreen, sources: sourcesScreen, add: addScreen, diag: diagScreen
  });
  registerTizenKeys();
  if (/tizen/i.test(navigator.userAgent) && !(window as any).webapis) script("$WEBAPIS/webapis/webapis.js").then(undefined, function () { /* no Samsung API for hosted pages on this model */ });

  // the home screen may be drawn before the version is known
  var built = function (i: any): void { applyBuildInfo(i); var el = document.querySelector(".about .ver"); if (el) el.textContent = config.version; };
  if (config.widget) built((window as any).YAI_W);
  else fetch("/tv/build.json").then(function (r) { return r.ok ? r.json() : null; }).then(function (i) { if (i) built(i); }, function () { /* offline */ });
  // another app came to the front: the line and the decoder are given back, and taken again on return
  if (config.widget) document.addEventListener("visibilitychange", function () { player.rest(document.hidden); if (document.hidden) stopRadio(); });

  var want = (location.hash.match(/^#\/(\w+)/) || [])[1];
  if (!S.token && !S.welcomed) reset("link", { first: true });
  else if (S.token && S.profiles.length > 1 && !S.profileId) reset("who");
  else { reset("home"); if (want && /^(tv|guide|movies|series|radio|favs|search|settings|diag|sources|add)$/.test(want)) go(want); }

  if (S.token) wakeGateway();
  warm(6000); // the engines are taken in before a release can remove them
  if (S.token) sync().then(function () {
    if (player.isOpen() || hasDialog()) return;
    // the chosen profile is gone: ask again instead of showing everybody's playlists
    if (S.profiles.length > 1 && !S.profileId) reset("who"); else if (route().name === "home") repaint();
  }, function (e) {
    if (e instanceof AccountApiError || (e && e.status)) if (e.status === 401 || e.code === "account_blocked") { signOut(); save(); if (player.isOpen()) player.close(); reset("link", { first: true }); }
  });

  function back(): void {
    if (hasDialog()) { closeTop(); return; }
    if (player.isOpen()) { player.back(); return; }
    if (!goBack()) confirm(L("Выйти из YAiPlayer?", "Leave YAiPlayer?", "YAiPlayer beenden?"), "", L("Выйти", "Leave", "Beenden"), exitToHost);
  }

  // a phone has no Back key, and inside Media Station X the swipe does not reach the page
  if (!isTv() && ("ontouchstart" in window || (navigator as any).maxTouchPoints > 0)) touchBack(root, back, function () { return hasDialog() || player.isOpen() || canGoBack(); });

  window.addEventListener("keydown", function (ev) {
    var last = document.getElementById("lastkey");
    if (last) last.textContent = ev.keyCode + (ev.key ? "  " + ev.key : "");
    if (ev.ctrlKey || ev.metaKey || ev.altKey) return;
    var a = document.activeElement as HTMLInputElement, typing = !!a && a.tagName === "INPUT" && !a.readOnly;
    var m = mapKey(ev);
    if (typing) {
      // in a text field the keyboard belongs to the text; only leaving it is ours
      if (ev.keyCode === 27 || ev.keyCode === 10009 || ev.keyCode === 461) { ev.preventDefault(); a.blur(); return; }
      if (ev.keyCode === 38 || ev.keyCode === 40 || ev.keyCode === 13) { ev.preventDefault(); a.blur(); move(ev.keyCode === 38 ? "up" : "down"); }
      return;
    }
    if (hasDialog()) {
      if (ev.key === "Backspace" && typeInto("\b")) { ev.preventDefault(); return; }
      if (ev.key && ev.key.length === 1 && typeInto(ev.key)) { ev.preventDefault(); return; }
    }
    if (!m) return;
    ev.preventDefault();
    // the remote's own play and stop keys work the radio while no picture is open
    if (!player.isOpen() && radioNow.st && (m.action === "playpause" || (m.action === "play" && !radioOn()) || ((m.action === "pause" || m.action === "stop") && radioOn()))) { toggleRadio(); return; }
    if (m.action === "up" || m.action === "down" || m.action === "left" || m.action === "right") {
      // a held key on a slow TV: steps that came while the last one was still being drawn are dropped, not queued
      var lag = performance.now() - ev.timeStamp, t = Date.now();
      if (ev.repeat && ((lag > 90 && lag < 60000) || t - lastMove < 45)) return;
      lastMove = t;
      touched();
      window.requestAnimationFrame(function () { lastMove = Date.now(); });
    }
    if (m.action === "back") { back(); return; }
    if (player.isOpen() && player.failedKey(m.action)) return;
    if (!hasDialog() && player.isOpen() && player.key(m.action, m.digit)) return;
    if (m.action === "up" || m.action === "down" || m.action === "left" || m.action === "right") move(m.action);
    else if (m.action === "ok") { if (!ev.repeat) press(); }
  });
  window.addEventListener("paste", function (ev: any) {
    var t = ev.clipboardData && ev.clipboardData.getData("text");
    if (t && typeInto(String(t).trim())) ev.preventDefault();
  });

  // Mouse, air mouse, touch: what is under the pointer is what gets pressed.
  var px = -1, py = -1;
  root.addEventListener("mousemove", function (ev) {
    if (ev.clientX === px && ev.clientY === py) return; // the page moved under a still pointer
    px = ev.clientX; py = ev.clientY;
    var el = hit(ev.target);
    if (el && el !== current() && !(document.activeElement && document.activeElement.tagName === "INPUT")) focus(el, true);
  });
  root.addEventListener("click", function (ev) {
    var el = hit(ev.target);
    if (!el) return;
    focus(el, true);
    if ((ev.target as HTMLElement).tagName === "INPUT" && !(ev.target as HTMLInputElement).readOnly) return;
    press();
  });
  root.addEventListener("contextmenu", function (ev) { if (isTv()) ev.preventDefault(); });
  window.addEventListener("popstate", function () { /* the address only mirrors the screen */ });

  var rs = 0;
  window.addEventListener("resize", function () { clearTimeout(rs); rs = window.setTimeout(function () { applyLook(); if (!player.isOpen() && !hasDialog() && document.activeElement!.tagName !== "INPUT") repaint(); }, 250); });
}
