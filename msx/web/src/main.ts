import "./app/polyfills";
import "./styles/tokens.css";
import "./styles/base.css";
import { parseHash, go } from "./app/router";
import { loadState, saveState, ensureDemo, defaultState, isDemo } from "./app/state";
import { FocusEngine } from "./input/focus-engine";
import { BackStack } from "./input/back-stack";
import { mapKey } from "./input/keymap";
import { registerTizenKeys } from "./platform/keys-tizen";
import { exitToHost } from "./platform/exit";
import { t, setLang } from "./app/i18n";
import {
  render, afterRender, stopPlayer, playerCmd, ViewCtx, loadM3uFromUrl, bootEpgDemo,
  doLogin, restoreToken, makePairPin, diagNetwork, diagMixed, testPlay, applyBigList, cacheClear,
  loadXmltvFromUrl
} from "./screens/app-view";
import { applyBuildInfo, config } from "./app/config";
import { AccountApiError } from "./account/api";
import { syncAccount } from "./account/sync";
import { xtreamApi, parseXtreamStreams, xtreamLiveUrl, xtreamVodUrl } from "./data/xtream";
import { stalkerHandshake, stalkerChannels, stalkerVod } from "./data/stalker";

var root = document.getElementById("app") as HTMLElement;
var focus = new FocusEngine();
var back = new BackStack();
var state = loadState();
setLang(state.settings.lang);

var ctx: ViewCtx = {
  state: state,
  screen: "login",
  query: {},
  dialog: null,
  toast: null,
  error: null,
  loading: false,
  liveGroup: "",
  liveQuery: "",
  liveIndex: 0,
  osd: true,
  pinBuf: "",
  kbTarget: "login",
  kbValue: "",
  pairPin: "",
  pairTimer: null,
  keyLog: [],
  diagReport: "",
  playerError: null,
  proxyOn: false,
  virtStart: 0,
  loginName: "",
  loginPass: "",
  movieIndex: 0,
  xtUser: "",
  xtPass: "",
  stalkerMac: "",
  aspect: "contain",
  infoOpen: false
};

var loginName = "";
var loginPass = "";
var pendingProfile: string | null = null;
var digitBuf = "";
var digitTimer: number | null = null;

function persist() { saveState(ctx.state); }

function paint(keepFocus?: boolean) {
  var prev = keepFocus ? focus.currentId : (focus.restore(ctx.screen) || focus.currentId);
  root.innerHTML = render(ctx);
  afterRender(ctx, root);
  focus.apply(root, prev);
}

function navigate(name: string, query?: { [k: string]: string }, push?: boolean) {
  focus.remember(ctx.screen);
  stopPlayer(ctx);
  ctx.screen = name;
  ctx.query = query || {};
  ctx.error = null;
  ctx.dialog = null;
  ctx.osd = true;
  ctx.playerError = null;
  if (push !== false) back.push({ name: name, params: ctx.query });
  go(name, query);
  paint();
}

var toastTimer: number | null = null;
function showToast(msg: string) {
  ctx.toast = msg;
  paint(true);
  if (toastTimer) clearTimeout(toastTimer);
  toastTimer = window.setTimeout(function () { ctx.toast = null; toastTimer = null; paint(true); }, 2200);
}

async function boot() {
  try {
    var info = await fetch("/tv/build.json").then(function (r) { return r.ok ? r.json() : null; }).catch(function () { return null; });
    if (info) applyBuildInfo(info);
  } catch (e) { /* local */ }
  registerTizenKeys();
  await restoreToken(ctx.state);
  if (ctx.state.token && !config.mock) {
    try {
      var synced = await syncAccount(ctx.state.token, ctx.state.activeProfileId || "main", ctx.state.sources, ctx.state.favorites, ctx.state.dataKeyB64);
      ctx.state.sources = synced.sources;
      ctx.state.favorites = synced.favorites;
      persist();
    } catch (e401) {
      if (e401 instanceof AccountApiError && e401.status === 401) {
        ctx.state = defaultState();
        persist();
        localStorage.removeItem("yai.token.sealed");
      }
    }
  }
  if (isDemo()) await bootEpgDemo();
  if (config.mock || /[?&]mock=1/.test(location.search) || /[?&]e2e=1/.test(location.search)) {
    ensureDemo(ctx.state);
  }
  var route = parseHash();
  if (route.name === "diag" || route.name === "report") {
    ctx.screen = route.name;
    ctx.query = route.query;
    back.reset({ name: route.name });
  } else if (ctx.state.token || ctx.state.guest) {
    if (!ctx.state.activeProfileId) {
      ctx.screen = "profiles";
      back.reset({ name: "profiles" });
    } else {
      ctx.screen = route.name === "home" || !route.name ? "home" : route.name;
      ctx.query = route.query;
      back.reset({ name: ctx.screen });
      if (ctx.state.lastChannelUrl && ctx.screen === "home" && !/[?&]e2e=1/.test(location.search) && !/[?&]mock=1/.test(location.search)) {
        ctx.screen = "player";
        ctx.query = { url: ctx.state.lastChannelUrl, title: ctx.state.lastChannelName || "" };
        back.reset({ name: "home" });
        back.push({ name: "player", params: ctx.query });
      }
    }
  } else {
    ctx.screen = "login";
    back.reset({ name: "login" });
  }
  if (/[?&]e2e=1/.test(location.search) && route.name !== "diag") {
    ctx.screen = "login";
    back.reset({ name: "login" });
  }
  paint();
}

function currentProfile() {
  for (var i = 0; i < ctx.state.profiles.length; i++) if (ctx.state.profiles[i].id === ctx.state.activeProfileId) return ctx.state.profiles[i];
  return null;
}

async function activateProfile(id: string) {
  var p = null;
  for (var i = 0; i < ctx.state.profiles.length; i++) if (ctx.state.profiles[i].id === id) p = ctx.state.profiles[i];
  if (!p) return;
  if (p.pin) {
    pendingProfile = id;
    ctx.pinBuf = "";
    navigate("pin");
    return;
  }
  ctx.state.activeProfileId = id;
  persist();
  navigate("home");
}

function onOk(el: HTMLElement | null) {
  if (!el) return;
  var act = el.getAttribute("data-act");
  var goTo = el.getAttribute("data-go");
  var play = el.getAttribute("data-play");
  var key = el.getAttribute("data-key");
  var pin = el.getAttribute("data-pin");
  var profile = el.getAttribute("data-profile");
  var group = el.getAttribute("data-group");
  var movie = el.getAttribute("data-movie");
  if (goTo) { navigate(goTo); return; }
  if (play) {
    var title = el.getAttribute("data-title") || "";
    ctx.state.lastChannelUrl = play;
    ctx.state.lastChannelName = title;
    persist();
    var chidPlay = el.getAttribute("data-chid") || "";
    var epid = el.getAttribute("data-epid");
    if (epid) { ctx.state.watched[epid] = true; persist(); }
    navigate("player", { url: play, title: title, chid: chidPlay });
    return;
  }
  if (el.getAttribute("data-play-name")) {
    var nm = el.getAttribute("data-play-name") || "";
    for (var i = 0; i < ctx.state.channels.length; i++) {
      if (ctx.state.channels[i].name === nm) {
        navigate("player", { url: ctx.state.channels[i].url, title: nm });
        return;
      }
    }
  }
  if (profile) { activateProfile(profile); return; }
  if (group) { ctx.liveGroup = group; ctx.virtStart = 0; paint(); return; }
  if (movie) {
    ctx.movieIndex = parseInt(movie, 10) || 0;
    navigate("movie");
    return;
  }
  if (key) {
    if (key === "bs") ctx.kbValue = ctx.kbValue.slice(0, -1);
    else ctx.kbValue += key;
    if (ctx.kbTarget === "login") loginName = ctx.kbValue;
    if (ctx.kbTarget === "password") loginPass = ctx.kbValue;
    if (ctx.kbTarget === "search") ctx.liveQuery = ctx.kbValue;
    if (ctx.kbTarget === "xtuser") ctx.xtUser = ctx.kbValue;
    if (ctx.kbTarget === "xtpass") ctx.xtPass = ctx.kbValue;
    if (ctx.kbTarget === "mac") ctx.stalkerMac = ctx.kbValue;
    ctx.loginName = loginName;
    ctx.loginPass = loginPass;
    paint(true);
    return;
  }
  if (pin) {
    if (pin === "bs") ctx.pinBuf = ctx.pinBuf.slice(0, -1);
    else if (ctx.pinBuf.length < 4) ctx.pinBuf += pin;
    if (ctx.pinBuf.length === 4) {
      var prof = null;
      for (var pi = 0; pi < ctx.state.profiles.length; pi++) if (ctx.state.profiles[pi].id === pendingProfile) prof = ctx.state.profiles[pi];
      if (prof && prof.pin === ctx.pinBuf) {
        ctx.state.activeProfileId = prof.id;
        persist();
        navigate("home");
      } else {
        ctx.pinBuf = "";
        showToast(t("wrongPin"));
      }
    } else paint(true);
    return;
  }
  if (!act) return;
  if (act === "retry") { ctx.error = null; paint(); return; }
  if (act === "kb-login") { ctx.kbTarget = "login"; ctx.kbValue = loginName; paint(); return; }
  if (act === "kb-pass") { ctx.kbTarget = "password"; ctx.kbValue = loginPass; paint(); return; }
  if (act === "guest") {
    ctx.state.guest = true;
    persist();
    navigate("profiles");
    return;
  }
  if (act === "do-login") {
    ctx.loading = true; paint();
    doLogin(loginName, loginPass, ctx.state).then(function () {
      ctx.loading = false;
      if (ctx.state.token && !config.mock) {
        return syncAccount(ctx.state.token, ctx.state.activeProfileId || "main", ctx.state.sources, ctx.state.favorites, ctx.state.dataKeyB64).then(function (r) {
          ctx.state.sources = r.sources;
          ctx.state.favorites = r.favorites;
          persist();
          navigate("profiles");
        });
      }
      navigate("profiles");
    }).catch(function (e) {
      ctx.loading = false;
      if (e instanceof AccountApiError && (e.status === 401 || e.code === "unauthorized")) ctx.error = t("errorAuth");
      else if (e instanceof AccountApiError && e.code === "network") ctx.error = t("errorNetwork");
      else ctx.error = t("errorGeneric");
      paint();
    });
    return;
  }
  if (act === "new-profile") {
    var id = "p" + Date.now();
    ctx.state.profiles.push({ id: id, name: "Профиль " + ctx.state.profiles.length, pin: "0000", guest: false });
    persist();
    paint();
    return;
  }
  if (act === "kb-m3u") { ctx.kbTarget = "m3u"; ctx.kbValue = ""; paint(); return; }
  if (act === "kb-xtream") { ctx.kbTarget = "xtream"; ctx.kbValue = ""; paint(); return; }
  if (act === "kb-stalker") { ctx.kbTarget = "stalker"; ctx.kbValue = ""; paint(); return; }
  if (act === "kb-search") { ctx.kbTarget = "search"; ctx.kbValue = ctx.liveQuery; paint(); return; }
  if (act === "check-m3u" || act === "save-m3u") {
    var url = ctx.kbTarget === "m3u" ? ctx.kbValue : "";
    if (!url) { showToast(t("m3uUrl")); return; }
    ctx.loading = true; paint();
    loadM3uFromUrl(url).then(function (pl) {
      ctx.loading = false;
      if (!pl.channels.length) { ctx.error = t("emptyPlaylist"); paint(); return; }
      if (act === "save-m3u") {
        ctx.state.channels = pl.channels;
        ctx.state.sources.push({ id: "src_" + Date.now(), type: "m3u", name: "M3U", url: url, epgUrl: pl.epgUrl });
        persist();
        if (pl.epgUrl) loadXmltvFromUrl(pl.epgUrl).catch(function () { /* guide optional */ });
        navigate("live");
      } else {
        showToast(String(pl.channels.length));
        paint();
      }
    }).catch(function () {
      ctx.loading = false;
      ctx.error = t("errorNetwork");
      paint();
    });
    return;
  }
  if (act === "kb-xtuser") { ctx.kbTarget = "xtuser"; ctx.kbValue = ctx.xtUser; paint(); return; }
  if (act === "kb-xtpass") { ctx.kbTarget = "xtpass"; ctx.kbValue = ctx.xtPass; paint(); return; }
  if (act === "kb-mac") { ctx.kbTarget = "mac"; ctx.kbValue = ctx.stalkerMac; paint(); return; }
  if (act === "save-xtream") {
    var base = ctx.kbTarget === "xtream" ? ctx.kbValue : "";
    if (!base) { showToast(t("server")); return; }
    ctx.loading = true; paint();
    var auth = { base: base, username: ctx.xtUser || "user", password: ctx.xtPass || "pass" };
    fetch(xtreamApi(auth, "get_live_streams")).then(function (r) { return r.json(); }).then(function (json) {
      var streams = parseXtreamStreams(json);
      var chans: any[] = [];
      for (var si = 0; si < streams.length; si++) {
        chans.push({
          name: streams[si].name || ("CH " + si),
          url: xtreamLiveUrl(auth, String(streams[si].stream_id || si), "ts"),
          group: String(streams[si].category_id || ""),
          tvgId: String(streams[si].epg_channel_id || streams[si].stream_id || si),
          tvgName: streams[si].name || "",
          tvgLogo: "",
          tvgChno: String(streams[si].num || si + 1),
          catchup: streams[si].tv_archive ? "1" : "",
          extras: {}
        });
      }
      return fetch(xtreamApi(auth, "get_vod_streams")).then(function (r2) { return r2.json(); }).then(function (vod) {
        var movies = [];
        var vs = parseXtreamStreams(vod);
        for (var vi = 0; vi < vs.length; vi++) {
          movies.push({ id: String(vs[vi].stream_id || vi), name: vs[vi].name || "", year: vs[vi].year || "", rating: vs[vi].rating || "", plot: vs[vi].plot || "", url: xtreamVodUrl(auth, String(vs[vi].stream_id || vi), vs[vi].container_extension || "mp4") });
        }
        ctx.loading = false;
        if (chans.length) ctx.state.channels = chans;
        if (movies.length) ctx.state.movies = movies;
        ctx.state.sources.push({ id: "src_" + Date.now(), type: "xtream", name: "Xtream", url: base, username: auth.username, password: auth.password });
        persist();
        navigate("live");
      });
    }).catch(function () {
      ctx.loading = false;
      ctx.error = t("errorNetwork");
      paint();
    });
    return;
  }
  if (act === "save-stalker") {
    var portal = ctx.kbTarget === "stalker" ? ctx.kbValue : "";
    if (!portal) { showToast(t("stalker")); return; }
    ctx.loading = true; paint();
    stalkerHandshake(portal, ctx.stalkerMac || "00:1A:79:00:00:01", ctx.state.token).then(function (session) {
      return stalkerChannels(session, ctx.state.token).then(function (list) {
        return stalkerVod(session, ctx.state.token).then(function (vod) {
          var chans: any[] = [];
          for (var i = 0; i < list.length; i++) {
            chans.push({ name: list[i].name || ("P" + i), url: list[i].cmd || list[i].url || "", group: list[i].tv_genre_id || "", tvgId: String(list[i].id || i), tvgName: list[i].name || "", tvgLogo: "", tvgChno: String(i + 1), catchup: "", extras: {} });
          }
          var movies = [];
          for (var v = 0; v < vod.length; v++) movies.push({ id: String(vod[v].id || v), name: vod[v].name || "", year: vod[v].year || "", rating: vod[v].rating || "", plot: vod[v].description || "", url: vod[v].cmd || "" });
          ctx.loading = false;
          if (chans.length) ctx.state.channels = chans;
          if (movies.length) ctx.state.movies = movies;
          ctx.state.sources.push({ id: "src_" + Date.now(), type: "stalker", name: "Portal", url: portal, mac: ctx.stalkerMac });
          persist();
          navigate("live");
        });
      });
    }).catch(function () {
      ctx.loading = false;
      ctx.error = t("errorNetwork");
      paint();
    });
    return;
  }
  if (act === "pair-phone") {
    ctx.pairPin = makePairPin();
    paint();
    if (ctx.pairTimer) clearInterval(ctx.pairTimer);
    ctx.pairTimer = window.setInterval(function () {
      try {
        fetch("http://127.0.0.1:4190/pair/mailbox?pin=" + encodeURIComponent(ctx.pairPin)).then(function (r) { return r.ok ? r.json() : null; }).then(function (box) {
          if (box && (box.url || box.text)) localStorage.setItem("yai.pair." + ctx.pairPin, JSON.stringify(box));
        }).catch(function () { /* mailbox optional */ });
        var raw = localStorage.getItem("yai.pair." + ctx.pairPin);
        if (raw) {
          var data = JSON.parse(raw);
          if (data.text) {
            import("./data/m3u").then(function (mod) {
              var pl = mod.parseM3u(data.text);
              ctx.state.channels = pl.channels;
              persist();
              showToast("OK " + pl.channels.length);
              navigate("live");
            });
          } else if (data.url) {
            loadM3uFromUrl(data.url).then(function (pl) {
              ctx.state.channels = pl.channels;
              persist();
              showToast("OK " + pl.channels.length);
              navigate("live");
            }).catch(function () { showToast(t("errorNetwork")); });
          }
        }
      } catch (e) { /* ignore */ }
    }, 2000);
    return;
  }
  if (act === "lang") {
    ctx.state.settings.lang = ctx.state.settings.lang === "ru" ? "en" : ctx.state.settings.lang === "en" ? "de" : "ru";
    persist(); paint(); return;
  }
  if (act === "subsize") { ctx.state.settings.subtitleSize = ctx.state.settings.subtitleSize === 100 ? 130 : 100; persist(); paint(); return; }
  if (act === "buffer") { ctx.state.settings.buffer = ctx.state.settings.buffer === 20 ? 40 : 20; persist(); paint(); return; }
  if (act === "hw") { ctx.state.settings.hwAccel = !ctx.state.settings.hwAccel; persist(); paint(); return; }
  if (act === "tz") { ctx.state.settings.tzShiftMin = ctx.state.settings.tzShiftMin === 0 ? 60 : 0; persist(); paint(); return; }
  if (act === "fav-movie") {
    var mv = ctx.state.movies[ctx.movieIndex];
    if (mv) {
      ctx.state.favorites.push({ t: "VOD", name: mv.name, at: Date.now(), rid: mv.id });
      persist();
      showToast(t("favorites"));
    }
    return;
  }
  if (act === "retry-play") { ctx.playerError = null; paint(); return; }
  if (act === "about") { showToast(config.version + " " + config.buildDate); return; }
  if (act === "cache") { cacheClear(); showToast(t("clearCache")); return; }
  if (act === "signout") {
    ctx.state = defaultState();
    persist();
    localStorage.removeItem("yai.token.sealed");
    navigate("login");
    return;
  }
  if (act === "new-folder") {
    ctx.state.folders.push({ id: "f" + Date.now(), name: "Папка " + (ctx.state.folders.length + 1), keys: [] });
    persist(); paint(); return;
  }
  if (act === "pause") { playerCmd("pause"); return; }
  if (act === "ff") { playerCmd("ff"); return; }
  if (act === "rw") { playerCmd("rw"); return; }
  if (act === "audio") { showToast(t("audio")); return; }
  if (act === "subs") { showToast(t("subtitles")); return; }
  if (act === "aspect") {
    ctx.aspect = ctx.aspect === "contain" ? "cover" : ctx.aspect === "cover" ? "fill" : "contain";
    var vid = root.querySelector("#v") as HTMLVideoElement;
    if (vid) vid.style.objectFit = ctx.aspect;
    showToast(t("aspect") + ": " + ctx.aspect);
    return;
  }
  if (act === "sinfo") { ctx.infoOpen = !ctx.infoOpen; ctx.osd = true; paint(true); return; }
  if (act === "exit-yes") { exitToHost(); return; }
  if (act === "exit-no" || act === "dlg-close") { ctx.dialog = null; paint(); return; }
  if (act === "copy-report") { ctx.dialog = "report"; paint(); return; }
  if (act === "test-hls" || act === "test-ts" || act === "test-mp4") {
    var kind = act.slice(5);
    testPlay(kind).then(function (line) {
      ctx.diagReport += line + "\n";
      showToast(line);
    });
    return;
  }
  if (act === "test-net") {
    diagNetwork().then(function (line) { ctx.diagReport += line + "\n"; showToast(line); });
    return;
  }
  if (act === "test-mix") {
    diagMixed().then(function (line) { ctx.diagReport += line + "\n"; showToast(line); });
    return;
  }
}

function onBack() {
  if (ctx.dialog) { ctx.dialog = null; paint(); return; }
  if (ctx.screen === "player") {
    var prev = back.pop();
    if (prev) { ctx.screen = prev.name; ctx.query = prev.params || {}; stopPlayer(ctx); go(ctx.screen, ctx.query); paint(); }
    else navigate("live");
    return;
  }
  var popped = back.pop();
  if (popped) {
    ctx.screen = popped.name;
    ctx.query = popped.params || {};
    go(ctx.screen, ctx.query);
    paint();
    return;
  }
  ctx.dialog = "exit";
  paint();
}

function zap(delta: number) {
  if (!ctx.state.channels.length) return;
  var idx = ctx.liveIndex + delta;
  if (idx < 0) idx = ctx.state.channels.length - 1;
  if (idx >= ctx.state.channels.length) idx = 0;
  ctx.liveIndex = idx;
  var c = ctx.state.channels[idx];
  navigate("player", { url: c.url, title: c.name });
}

function typeIntoKb(ch: string) {
  ctx.kbValue += ch;
  if (ctx.kbTarget === "login") loginName = ctx.kbValue;
  if (ctx.kbTarget === "password") loginPass = ctx.kbValue;
  if (ctx.kbTarget === "search") ctx.liveQuery = ctx.kbValue;
  if (ctx.kbTarget === "xtuser") ctx.xtUser = ctx.kbValue;
  if (ctx.kbTarget === "xtpass") ctx.xtPass = ctx.kbValue;
  if (ctx.kbTarget === "mac") ctx.stalkerMac = ctx.kbValue;
  ctx.loginName = loginName;
  ctx.loginPass = loginPass;
  paint(true);
}

window.addEventListener("keydown", function (ev) {
  var mapped = mapKey(ev);
  ctx.keyLog.push((ev.keyCode || 0) + " " + (ev.key || "") + " " + (ev.code || ""));
  if (ctx.keyLog.length > 20) ctx.keyLog.shift();
  if (ctx.kbTarget && (ctx.screen === "login" || ctx.screen === "add-source" || ctx.screen === "search" || ctx.screen === "live")) {
    if (ev.key === "Backspace") {
      ev.preventDefault();
      ctx.kbValue = ctx.kbValue.slice(0, -1);
      typeIntoKb("");
      return;
    }
    if (ev.key && ev.key.length === 1) {
      ev.preventDefault();
      typeIntoKb(ev.key);
      return;
    }
  }
  if (!mapped) return;
  if (mapped.action === "back") { ev.preventDefault(); onBack(); return; }
  if (ctx.dialog) {
    if (mapped.action === "left" || mapped.action === "right" || mapped.action === "up" || mapped.action === "down") {
      ev.preventDefault(); focus.move(root, mapped.action); return;
    }
    if (mapped.action === "ok") { ev.preventDefault(); onOk(focus.currentEl(root)); return; }
  }
  if (mapped.action === "up" || mapped.action === "down" || mapped.action === "left" || mapped.action === "right") {
    ev.preventDefault();
    if (ctx.screen === "live" && mapped.action === "down") {
      var listLen = ctx.state.channels.length;
      if (ctx.virtStart + 12 < listLen) { /* virtual window moves with focus */ }
    }
    var moved = focus.move(root, mapped.action);
    var fel = focus.currentEl(root);
    var idxAttr = fel ? fel.getAttribute("data-idx") : null;
    if (idxAttr && ctx.screen === "live") {
      var nIdx = parseInt(idxAttr, 10);
      if (nIdx >= ctx.virtStart + 10) { ctx.virtStart = Math.max(0, nIdx - 4); paint(); return; }
      if (nIdx < ctx.virtStart) { ctx.virtStart = Math.max(0, nIdx - 2); paint(); return; }
    }
    if (!moved && ctx.screen === "live" && mapped.action === "down") {
      ctx.virtStart = Math.min(ctx.virtStart + 8, Math.max(0, ctx.state.channels.length - 12));
      paint();
    }
    if (!moved && ctx.screen === "live" && mapped.action === "up") {
      ctx.virtStart = Math.max(0, ctx.virtStart - 8);
      paint();
    }
    if (!moved && ctx.screen === "epg" && mapped.action === "down") {
      ctx.virtStart = Math.min(ctx.virtStart + 4, Math.max(0, ctx.state.channels.length - 10));
      paint();
    }
    if (!moved && ctx.screen === "epg" && mapped.action === "up") {
      ctx.virtStart = Math.max(0, ctx.virtStart - 4);
      paint();
    }
    return;
  }
  if (mapped.action === "ok") { ev.preventDefault(); onOk(focus.currentEl(root)); return; }
  if (mapped.action === "playpause" || mapped.action === "pause") { playerCmd("pause"); ctx.osd = true; paint(true); return; }
  if (mapped.action === "play") { playerCmd("play"); return; }
  if (mapped.action === "ff") { playerCmd("ff30"); return; }
  if (mapped.action === "rw") { playerCmd("rw30"); return; }
  if (mapped.action === "stop") { onBack(); return; }
  if (mapped.action === "chup") { zap(1); return; }
  if (mapped.action === "chdown") { zap(-1); return; }
  if (mapped.action === "info") { ctx.osd = true; ctx.infoOpen = true; paint(true); return; }
  if (mapped.action === "red") { navigate("favorites"); return; }
  if (mapped.action === "green") { navigate("search"); return; }
  if (mapped.action === "yellow") {
    var el = focus.currentEl(root);
    if (el && el.getAttribute("data-title")) {
      ctx.state.favorites.push({ t: "LIVE", name: el.getAttribute("data-title") || "", at: Date.now(), rid: el.getAttribute("data-chid") || "" });
      persist();
      showToast(t("favorites"));
    }
    return;
  }
  if (mapped.action === "digit" && typeof mapped.digit === "number") {
    var digit = mapped.digit;
    if (ctx.screen === "pin") {
      onOk(({ getAttribute: function (n: string) { return n === "data-pin" ? String(digit) : null; } } as any));
      return;
    }
    digitBuf += String(digit);
    if (digitTimer) clearTimeout(digitTimer);
    digitTimer = window.setTimeout(function () {
      var num = parseInt(digitBuf, 10);
      digitBuf = "";
      if (!num) return;
      var i = num - 1;
      if (ctx.state.channels[i]) {
        ctx.liveIndex = i;
        navigate("player", { url: ctx.state.channels[i].url, title: ctx.state.channels[i].name });
      }
    }, 800);
  }
});

window.addEventListener("click", function (ev) {
  var el = ev.target as HTMLElement;
  while (el && el !== root && !el.getAttribute("data-fid")) el = el.parentNode as HTMLElement;
  if (el && el.getAttribute("data-fid")) {
    focus.apply(root, el.getAttribute("data-fid"));
    onOk(el);
  }
});

window.addEventListener("hashchange", function () {
  var r = parseHash();
  if (r.name !== ctx.screen) {
    ctx.screen = r.name;
    ctx.query = r.query;
    paint();
  }
});

if (/[?&]big=1/.test(location.search)) applyBigList(ctx.state);

boot();
