import { t, setLang } from "../app/i18n";
import { AppState, saveState, ensureDemo } from "../app/state";
import { parseM3u } from "../data/m3u";
import { parseXmltv } from "../data/xmltv";
import { epgPut, epgNowNext, epgFor } from "../data/epg-store";
import { mockEpg, bigPlaylist } from "../data/mock-catalog";
import { detectCaps, pickEngine } from "../player/caps";
import { NativeEngine } from "../player/native-engine";
import { HlsEngine } from "../player/hls-engine";
import { TsEngine } from "../player/ts-engine";
import { PlayerEngine } from "../player/engine";
import { createRetry, nextRetryDelay, shouldRetry } from "../player/retry";
import { detectPlatform } from "../platform/detect";
import { qrSvg } from "../ui/qr";
import { config } from "../app/config";
import { apiCall, AccountApiError, errorText } from "../account/api";
import { unlockWithPassword, sealLocal, openLocal, b64u } from "../account/crypto";
import { proxyStreamUrl } from "../data/stalker";
import { cacheClear } from "../data/cache";

export interface ViewCtx {
  state: AppState;
  screen: string;
  query: { [k: string]: string };
  dialog: string | null;
  toast: string | null;
  error: string | null;
  loading: boolean;
  liveGroup: string;
  liveQuery: string;
  liveIndex: number;
  osd: boolean;
  pinBuf: string;
  kbTarget: string;
  kbValue: string;
  pairPin: string;
  pairTimer: number | null;
  keyLog: string[];
  diagReport: string;
  playerError: string | null;
  proxyOn: boolean;
  virtStart: number;
  loginName: string;
  loginPass: string;
  movieIndex: number;
  xtUser: string;
  xtPass: string;
  stalkerMac: string;
  aspect: string;
  infoOpen: boolean;
}

var engine: PlayerEngine | null = null;
var retryTimer: number | null = null;
var osdTimer: number | null = null;
var posTimer: number | null = null;

function esc(s: string): string {
  return String(s || "").replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;").replace(/"/g, "&quot;");
}

function fid(id: string): string {
  return ' tabindex="0" data-fid="' + id + '"';
}

export function navHtml(active: string): string {
  var items = [
    ["home", t("home")],
    ["live", t("live")],
    ["epg", t("epg")],
    ["vod", t("vod")],
    ["settings", t("settings")]
  ];
  var html = '<div class="nav">';
  for (var i = 0; i < items.length; i++) {
    html += '<div' + fid("nav-" + items[i][0]) + ' data-go="' + items[i][0] + '" class="focusable nav-item' + (active === items[i][0] ? " is-active" : "") + '">' + items[i][1] + "</div>";
  }
  html += "</div>";
  return html;
}

function top(title: string): string {
  return '<div class="topbar"><div class="brand"><img src="/tv/msx-logo.png" alt=""/><span>YAi</span>Player</div><div class="grow"></div><div class="muted">' + esc(title) + "</div></div>";
}

export function render(ctx: ViewCtx): string {
  setLang(ctx.state.settings.lang);
  var body = "";
  if (ctx.loading) body = '<div class="screen"><div class="spinner"></div><div class="muted">' + t("loading") + "</div></div>";
  else if (ctx.error) body = '<div class="screen"><div class="error-box"><div class="h1">' + esc(ctx.error) + '</div><div' + fid("retry") + ' class="focusable btn btn-primary" data-act="retry">' + t("retry") + "</div></div></div>";
  else if (ctx.screen === "login") body = renderLogin(ctx);
  else if (ctx.screen === "profiles") body = renderProfiles(ctx);
  else if (ctx.screen === "pin") body = renderPin(ctx);
  else if (ctx.screen === "home") body = renderHome(ctx);
  else if (ctx.screen === "live") body = renderLive(ctx);
  else if (ctx.screen === "epg") body = renderEpg(ctx);
  else if (ctx.screen === "vod") body = renderVod(ctx);
  else if (ctx.screen === "movie") body = renderMovie(ctx);
  else if (ctx.screen === "series") body = renderSeries(ctx);
  else if (ctx.screen === "favorites") body = renderFav(ctx);
  else if (ctx.screen === "search") body = renderSearch(ctx);
  else if (ctx.screen === "settings") body = renderSettings(ctx);
  else if (ctx.screen === "add-source") body = renderAdd(ctx);
  else if (ctx.screen === "diag") body = renderDiag(ctx);
  else if (ctx.screen === "player") body = renderPlayer(ctx);
  else if (ctx.screen === "report") body = renderReport(ctx);
  else body = renderHome(ctx);

  if (ctx.dialog === "exit") {
    body += '<div class="dialog-back"><div class="dialog"><div class="h1">' + t("exitTitle") + '</div><div' + fid("exit-yes") + ' class="focusable btn btn-primary" data-act="exit-yes">' + t("exitYes") + '</div><div' + fid("exit-no") + ' class="focusable btn" data-act="exit-no">' + t("exitNo") + "</div></div></div>";
  }
  if (ctx.dialog === "report") {
    body += '<div class="dialog-back"><div class="dialog"><div class="h1">' + t("copyReport") + '</div><pre>' + esc(ctx.diagReport) + '</pre><div' + fid("dlg-close") + ' class="focusable btn" data-act="dlg-close">' + t("back") + "</div></div></div>";
  }
  if (ctx.toast) body += '<div class="toast">' + esc(ctx.toast) + "</div>";
  return body;
}

function renderLogin(ctx: ViewCtx): string {
  return '<div class="screen">' + top(t("login")) +
    '<div class="h1">' + t("login") + "</div>" +
    '<div class="muted">' + t("tagline") + "</div>" +
    '<div class="field">' + t("loginName") + ": " + esc(ctx.kbTarget === "login" ? ctx.kbValue : ctx.loginName) + "</div>" +
    '<div class="field">' + t("password") + ": " + (ctx.kbTarget === "password" ? ctx.kbValue : ctx.loginPass).replace(/./g, "•") + "</div>" +
    '<div' + fid("login-user") + ' class="focusable btn" data-act="kb-login">' + t("loginName") + "</div>" +
    '<div' + fid("login-pass") + ' class="focusable btn" data-act="kb-pass">' + t("password") + "</div>" +
    '<div' + fid("login-go") + ' class="focusable btn btn-primary" data-act="do-login">' + t("signIn") + "</div>" +
    '<div' + fid("login-guest") + ' class="focusable btn" data-act="guest">' + t("guest") + "</div>" +
    keyboardHtml() +
    "</div>";
}

function keyboardHtml(): string {
  var keys = "1234567890qwertyuiopasdfghjklzxcvbnm-_.".split("");
  var html = '<div class="kb">';
  for (var i = 0; i < keys.length; i++) html += '<div' + fid("k-" + keys[i]) + ' class="focusable key" data-key="' + keys[i] + '">' + keys[i] + "</div>";
  html += '<div' + fid("k-sp") + ' class="focusable key" data-key=" " style="width:6.6rem">␣</div>';
  html += '<div' + fid("k-bs") + ' class="focusable key" data-key="bs">⌫</div>';
  html += "</div>";
  return html;
}

function renderProfiles(ctx: ViewCtx): string {
  var html = '<div class="screen">' + top(t("profiles")) + '<div class="h1">' + t("profiles") + '</div><div class="tiles">';
  for (var i = 0; i < ctx.state.profiles.length; i++) {
    var p = ctx.state.profiles[i];
    html += '<div' + fid("pf-" + p.id) + ' class="focusable tile" data-profile="' + esc(p.id) + '"><div class="ph"></div><div class="name">' + esc(p.name) + "</div></div>";
  }
  html += '<div' + fid("pf-new") + ' class="focusable tile" data-act="new-profile"><div class="ph"></div><div class="name">' + t("newProfile") + "</div></div>";
  html += "</div></div>";
  return html;
}

function renderPin(ctx: ViewCtx): string {
  var dots = '<div class="pin-dots">';
  for (var i = 0; i < 4; i++) dots += '<span class="' + (ctx.pinBuf.length > i ? "on" : "") + '"></span>';
  dots += "</div>";
  var html = '<div class="screen">' + top(t("pin")) + '<div class="h1">' + t("enterPin") + "</div>" + dots + '<div class="kb">';
  for (var d = 1; d <= 9; d++) html += '<div' + fid("pin-" + d) + ' class="focusable key" data-pin="' + d + '">' + d + "</div>";
  html += '<div' + fid("pin-0") + ' class="focusable key" data-pin="0">0</div>';
  html += '<div' + fid("pin-bs") + ' class="focusable key" data-pin="bs">⌫</div>';
  html += "</div></div>";
  return html;
}

function renderHome(ctx: ViewCtx): string {
  ensureDemo(ctx.state);
  var html = '<div class="screen">' + top(t("home"));
  if (ctx.state.lastChannelName) {
    html += '<div class="h2">' + t("continueWatch") + '</div><div' + fid("cont") + ' class="focusable tile" data-play="' + esc(ctx.state.lastChannelUrl || "") + '" data-title="' + esc(ctx.state.lastChannelName) + '"><div class="ph"></div><div class="name">' + esc(ctx.state.lastChannelName) + "</div></div>";
  }
  html += '<div class="h2">' + t("live") + '</div><div class="tiles">';
  var ch = ctx.state.channels.slice(0, 12);
  for (var i = 0; i < ch.length; i++) {
    html += '<div' + fid("hch-" + i) + ' class="focusable tile" data-play="' + esc(ch[i].url) + '" data-title="' + esc(ch[i].name) + '" data-chid="' + esc(ch[i].tvgId) + '"><div class="ph"></div><div class="name">' + esc(ch[i].name) + "</div></div>";
  }
  html += '</div><div class="tiles">';
  html += '<div' + fid("go-search") + ' class="focusable btn" data-go="search">' + t("search") + "</div>";
  html += '<div' + fid("go-fav") + ' class="focusable btn" data-go="favorites">' + t("favorites") + "</div>";
  html += '<div' + fid("go-add") + ' class="focusable btn" data-go="add-source">' + t("addSource") + "</div>";
  html += '<div' + fid("go-series") + ' class="focusable btn" data-go="series">' + t("series") + "</div>";
  html += "</div>" + navHtml("home") + "</div>";
  return html;
}

function groupsOf(ctx: ViewCtx): string[] {
  var g: { [k: string]: boolean } = {};
  var out = [t("allChannels")];
  for (var i = 0; i < ctx.state.channels.length; i++) {
    var name = ctx.state.channels[i].group || t("allChannels");
    if (!g[name]) { g[name] = true; if (name !== t("allChannels")) out.push(name); }
  }
  return out;
}

function filteredChannels(ctx: ViewCtx) {
  var q = (ctx.liveQuery || "").toLowerCase();
  var out = [];
  for (var i = 0; i < ctx.state.channels.length; i++) {
    var c = ctx.state.channels[i];
    if (ctx.liveGroup && ctx.liveGroup !== t("allChannels") && c.group !== ctx.liveGroup) continue;
    if (q && c.name.toLowerCase().indexOf(q) < 0) continue;
    out.push(c);
  }
  return out;
}

function renderLive(ctx: ViewCtx): string {
  ensureDemo(ctx.state);
  var groups = groupsOf(ctx);
  var list = filteredChannels(ctx);
  var html = '<div class="screen">' + top(t("live")) + '<div class="split"><div class="col-left">';
  html += '<div' + fid("live-search") + ' class="focusable item" data-act="kb-search">' + t("search") + ": " + esc(ctx.liveQuery) + "</div>";
  for (var i = 0; i < groups.length; i++) {
    html += '<div' + fid("grp-" + i) + ' class="focusable item" data-group="' + esc(groups[i]) + '">' + esc(groups[i]) + "</div>";
  }
  html += '</div><div class="col-right"><div class="virt" id="virt">';
  if (!list.length) html += '<div class="empty">' + (ctx.state.channels.length ? t("noResults") : t("emptyPlaylist")) + "</div>";
  var rowH = 72;
  var start = ctx.virtStart || 0;
  var vis = 12;
  html += '<div class="virt-inner">';
  html += '<div class="virt-spacer" style="height:' + (start * rowH) + 'px"></div>';
  for (var j = start; j < list.length && j < start + vis; j++) {
    var c = list[j];
    var nn = epgNowNext(c.tvgId, Date.now());
    var sub = nn.now ? nn.now.title : t("noProgram");
    if (nn.next) sub += " · " + nn.next.title;
    html += '<div' + fid("ch-" + j) + ' class="focusable item" data-play="' + esc(c.url) + '" data-title="' + esc(c.name) + '" data-chid="' + esc(c.tvgId) + '" data-idx="' + j + '"><b>' + esc(c.tvgChno || String(j + 1)) + "  " + esc(c.name) + '</b><div class="sub">' + esc(sub) + "</div></div>";
  }
  var rest = Math.max(0, list.length - start - vis);
  html += '<div class="virt-spacer" style="height:' + (rest * rowH) + 'px"></div>';
  html += "</div></div></div></div>" + navHtml("live") + "</div>";
  return html;
}

function renderEpg(ctx: ViewCtx): string {
  ensureDemo(ctx.state);
  var html = '<div class="screen">' + top(t("epg")) + '<div class="epg-grid">';
  var ch = ctx.state.channels.slice(ctx.virtStart || 0, (ctx.virtStart || 0) + 10);
  var now = Date.now() + (ctx.state.settings.tzShiftMin || 0) * 60000;
  html += '<div class="epg-row"><div class="epg-ch">' + t("epg") + "</div>";
  for (var h = 0; h < 6; h++) {
    var slot = new Date(now + h * 3600000);
    html += '<div class="epg-cell muted">' + slot.getHours() + ":00</div>";
  }
  html += "</div>";
  for (var i = 0; i < ch.length; i++) {
    html += '<div class="epg-row"><div class="epg-ch">' + esc(ch[i].name) + "</div>";
    var progs = epgFor(ch[i].tvgId);
    if (!progs.length) {
      html += '<div' + fid("epg-" + i + "-0") + ' class="focusable epg-cell" data-play="' + esc(ch[i].url) + '" data-title="' + esc(ch[i].name) + '">' + t("noProgram") + "</div>";
    }
    for (var p = 0; p < progs.length && p < 6; p++) {
      var pr = progs[p];
      var past = pr.stop < now;
      html += '<div' + fid("epg-" + i + "-" + p) + ' class="focusable epg-cell" data-play="' + esc(ch[i].url) + '" data-title="' + esc(pr.title) + '" data-archive="' + (past && ch[i].catchup ? "1" : "0") + '">' + esc(pr.title) + "</div>";
    }
    html += "</div>";
  }
  html += "</div>" + navHtml("epg") + "</div>";
  return html;
}

function renderVod(ctx: ViewCtx): string {
  ensureDemo(ctx.state);
  var html = '<div class="screen">' + top(t("vod")) + '<div class="h1">' + t("movies") + '</div><div class="tiles">';
  for (var i = 0; i < ctx.state.movies.length; i++) {
    var m = ctx.state.movies[i];
    html += '<div' + fid("mv-" + i) + ' class="focusable poster" data-movie="' + i + '"><div class="ph-poster"></div><div class="name" style="padding:0.5rem">' + esc(m.name) + "</div></div>";
  }
  html += "</div>" + navHtml("vod") + "</div>";
  return html;
}

function renderMovie(ctx: ViewCtx): string {
  ensureDemo(ctx.state);
  var m = ctx.state.movies[ctx.movieIndex] || ctx.state.movies[0];
  if (!m) return '<div class="screen">' + top(t("movies")) + '<div class="empty">' + t("empty") + "</div></div>";
  var pos = ctx.state.positions[m.url] || 0;
  var html = '<div class="screen">' + top(t("movieCard")) + '<div class="movie-card">';
  html += '<div class="poster"><div class="ph-poster"></div></div><div class="movie-meta">';
  html += '<div class="h1">' + esc(m.name) + "</div>";
  html += '<div class="muted">' + t("year") + ": " + esc(String(m.year || "")) + " · " + t("rating") + ": " + esc(String(m.rating || "")) + "</div>";
  html += '<div class="plot">' + esc(m.plot || "") + "</div>";
  html += '<div' + fid("mv-play") + ' class="focusable btn btn-primary" data-play="' + esc(m.url) + '" data-title="' + esc(m.name) + '">' + (pos > 5 ? t("resume") : t("player")) + "</div>";
  html += '<div' + fid("mv-fav") + ' class="focusable btn" data-act="fav-movie">' + t("favorites") + "</div>";
  html += "</div></div>" + navHtml("vod") + "</div>";
  return html;
}

function renderSeries(ctx: ViewCtx): string {
  ensureDemo(ctx.state);
  var html = '<div class="screen">' + top(t("series")) + '<div class="h1">' + t("series") + "</div>";
  for (var i = 0; i < ctx.state.series.length; i++) {
    var s = ctx.state.series[i];
    html += '<div class="h2">' + esc(s.name) + "</div>";
    for (var se = 0; se < s.seasons.length; se++) {
      var season = s.seasons[se];
      html += '<div class="muted">' + t("season") + " " + season.season + "</div>";
      for (var e = 0; e < season.episodes.length; e++) {
        var ep = season.episodes[e];
        var mark = ctx.state.watched[ep.id] ? " ✓" : "";
        html += '<div' + fid("ep-" + ep.id) + ' class="focusable item" data-play="' + esc(ep.url) + '" data-title="' + esc(ep.name) + '" data-epid="' + esc(ep.id) + '">' + esc(ep.name) + mark + "</div>";
      }
    }
  }
  html += navHtml("vod") + "</div>";
  return html;
}

function renderFav(ctx: ViewCtx): string {
  var html = '<div class="screen">' + top(t("favorites")) + '<div class="h1">' + t("favorites") + "</div>";
  html += '<div' + fid("new-folder") + ' class="focusable btn" data-act="new-folder">' + t("newFolder") + "</div>";
  for (var fi = 0; fi < ctx.state.folders.length; fi++) {
    html += '<div class="muted">' + t("folders") + ": " + esc(ctx.state.folders[fi].name) + "</div>";
  }
  if (!ctx.state.favorites.length) html += '<div class="empty">' + t("empty") + "</div>";
  for (var i = 0; i < ctx.state.favorites.length; i++) {
    var f = ctx.state.favorites[i];
    html += '<div' + fid("fv-" + i) + ' class="focusable item" data-play-name="' + esc(f.name) + '">' + esc(f.name) + "</div>";
  }
  html += navHtml("home") + "</div>";
  return html;
}

function renderSearch(ctx: ViewCtx): string {
  var html = '<div class="screen">' + top(t("search")) + '<div class="h1">' + t("search") + "</div>";
  html += '<div class="field">' + esc(ctx.liveQuery || t("searchHint")) + "</div>" + keyboardHtml();
  var q = (ctx.liveQuery || "").toLowerCase();
  var n = 0;
  if (q) {
    for (var i = 0; i < ctx.state.channels.length; i++) {
      if (ctx.state.channels[i].name.toLowerCase().indexOf(q) >= 0) {
        html += '<div' + fid("sq-" + i) + ' class="focusable item" data-play="' + esc(ctx.state.channels[i].url) + '" data-title="' + esc(ctx.state.channels[i].name) + '">' + esc(ctx.state.channels[i].name) + "</div>";
        n++;
      }
    }
    for (var mi = 0; mi < ctx.state.movies.length; mi++) {
      if (ctx.state.movies[mi].name.toLowerCase().indexOf(q) >= 0) {
        html += '<div' + fid("sm-" + mi) + ' class="focusable item" data-movie="' + mi + '">' + esc(ctx.state.movies[mi].name) + "</div>";
        n++;
      }
    }
    if (!n) html += '<div class="empty">' + t("noResults") + "</div>";
  }
  html += navHtml("home") + "</div>";
  return html;
}

function renderSettings(ctx: ViewCtx): string {
  var s = ctx.state.settings;
  return '<div class="screen">' + top(t("settings")) + '<div class="h1">' + t("settings") + "</div>" +
    '<div' + fid("set-lang") + ' class="focusable item" data-act="lang">' + t("language") + ": " + s.lang + "</div>" +
    '<div' + fid("set-prof") + ' class="focusable item" data-go="profiles">' + t("profiles") + "</div>" +
    '<div' + fid("set-src") + ' class="focusable item" data-go="add-source">' + t("sources") + "</div>" +
    '<div' + fid("set-sub") + ' class="focusable item" data-act="subsize">' + t("subtitleSize") + ": " + s.subtitleSize + "%</div>" +
    '<div' + fid("set-buf") + ' class="focusable item" data-act="buffer">' + t("buffer") + ": " + s.buffer + "</div>" +
    '<div' + fid("set-hw") + ' class="focusable item" data-act="hw">' + t("hwAccel") + ": " + (s.hwAccel ? "on" : "off") + "</div>" +
    '<div' + fid("set-tz") + ' class="focusable item" data-act="tz">' + t("tzShift") + ": " + s.tzShiftMin + "</div>" +
    '<div' + fid("set-about") + ' class="focusable item" data-act="about">' + t("about") + ": " + esc(config.version) + " " + esc(config.buildDate) + "</div>" +
    '<div' + fid("set-cache") + ' class="focusable item" data-act="cache">' + t("clearCache") + "</div>" +
    '<div' + fid("set-diag") + ' class="focusable item" data-go="diag">' + t("diagLink") + "</div>" +
    '<div' + fid("set-out") + ' class="focusable item" data-act="signout">' + t("signOut") + "</div>" +
    navHtml("settings") + "</div>";
}

function renderAdd(ctx: ViewCtx): string {
  var html = '<div class="screen">' + top(t("addSource")) + '<div class="h1">' + t("addSource") + "</div>";
  html += '<div class="field">' + t("m3uUrl") + ": " + esc(ctx.kbTarget === "m3u" ? ctx.kbValue : "") + "</div>";
  html += '<div' + fid("add-m3u") + ' class="focusable btn" data-act="kb-m3u">' + t("m3uUrl") + "</div>";
  html += '<div' + fid("add-check") + ' class="focusable btn" data-act="check-m3u">' + t("check") + "</div>";
  html += '<div' + fid("add-save") + ' class="focusable btn btn-primary" data-act="save-m3u">' + t("save") + "</div>";
  html += '<div class="field">' + t("server") + ": " + esc(ctx.kbTarget === "xtream" ? ctx.kbValue : "") + "</div>";
  html += '<div class="field">' + t("username") + ": " + esc(ctx.kbTarget === "xtuser" ? ctx.kbValue : ctx.xtUser) + "</div>";
  html += '<div class="field">' + t("password") + ": " + (ctx.kbTarget === "xtpass" ? ctx.kbValue : ctx.xtPass).replace(/./g, "•") + "</div>";
  html += '<div' + fid("add-xt") + ' class="focusable btn" data-act="kb-xtream">' + t("xtream") + " URL</div>";
  html += '<div' + fid("add-xt-user") + ' class="focusable btn" data-act="kb-xtuser">' + t("username") + "</div>";
  html += '<div' + fid("add-xt-pass") + ' class="focusable btn" data-act="kb-xtpass">' + t("password") + "</div>";
  html += '<div' + fid("add-xt-save") + ' class="focusable btn" data-act="save-xtream">' + t("xtream") + "</div>";
  html += '<div class="field">' + t("stalker") + ": " + esc(ctx.kbTarget === "stalker" ? ctx.kbValue : "") + " MAC " + esc(ctx.kbTarget === "mac" ? ctx.kbValue : ctx.stalkerMac) + "</div>";
  html += '<div' + fid("add-st") + ' class="focusable btn" data-act="kb-stalker">' + t("stalker") + "</div>";
  html += '<div' + fid("add-mac") + ' class="focusable btn" data-act="kb-mac">MAC</div>';
  html += '<div' + fid("add-st-save") + ' class="focusable btn" data-act="save-stalker">' + t("stalker") + "</div>";
  html += '<div' + fid("add-phone") + ' class="focusable btn" data-act="pair-phone">' + t("fromPhone") + "</div>";
  if (ctx.pairPin) {
    var pairUrl = (config.siteUrl || location.origin).replace(/\/+$/, "") + "/pair/?pin=" + ctx.pairPin;
    if (location.hostname === "127.0.0.1" || location.hostname === "localhost") pairUrl = location.origin + "/pair/?pin=" + ctx.pairPin;
    html += '<div class="h2">' + t("pairPin") + ": " + esc(ctx.pairPin) + "</div>";
    html += qrSvg(pairUrl, 180);
    html += '<div class="muted">' + t("pairWait") + "</div>";
  }
  html += keyboardHtml();
  html += '<div class="muted">Файл M3U можно загрузить со страницы телефона.</div>';
  html += "</div>";
  return html;
}

function renderDiag(ctx: ViewCtx): string {
  var p = detectPlatform();
  var caps = detectCaps();
  var html = '<div class="screen diag">' + top(t("diag")) + '<div class="h1">' + t("diag") + "</div><pre>";
  html += "UA: " + esc(p.ua) + "\n";
  html += "Chromium: " + (p.chromium || "?") + "\n";
  html += "Platform: " + p.name + "\n";
  html += "Screen: " + screen.width + "x" + screen.height + " dpr=" + (window.devicePixelRatio || 1) + "\n";
  html += "MSE: " + caps.mse + " H264=" + caps.h264 + " HEVC=" + caps.hevc + " AAC=" + caps.aac + " AC3=" + caps.ac3 + " EAC3=" + caps.eac3 + " VP9=" + caps.vp9 + " AV1=" + caps.av1 + "\n";
  html += "Native HLS: " + caps.nativeHls + "\n";
  html += "localStorage: " + hasLS() + " indexedDB: " + !!window.indexedDB + " cookies: " + navigator.cookieEnabled + "\n";
  html += "Keys:\n" + ctx.keyLog.join("\n");
  html += "</pre>";
  if (!ctx.diagReport) {
    ctx.diagReport = "UA: " + p.ua + "\nChromium: " + (p.chromium || "?") + "\nPlatform: " + p.name + "\nMSE H264=" + caps.h264 + " HLS=" + caps.nativeHls;
  }
  html += '<div' + fid("t-hls") + ' class="focusable btn" data-act="test-hls">' + t("playTest") + " HLS</div>";
  html += '<div' + fid("t-ts") + ' class="focusable btn" data-act="test-ts">' + t("playTest") + " TS</div>";
  html += '<div' + fid("t-mp4") + ' class="focusable btn" data-act="test-mp4">' + t("playTest") + " MP4</div>";
  html += '<div' + fid("t-net") + ' class="focusable btn" data-act="test-net">CORS / fetch</div>';
  html += '<div' + fid("t-mix") + ' class="focusable btn" data-act="test-mix">mixed content</div>';
  html += '<div' + fid("t-copy") + ' class="focusable btn btn-primary" data-act="copy-report">' + t("copyReport") + "</div>";
  html += '<div id="diag-out" class="muted"></div>';
  var packed = "";
  try { packed = btoa(unescape(encodeURIComponent(ctx.diagReport || "diag"))); } catch (e3) { packed = "diag"; }
  html += qrSvg(location.origin + "/tv/#/report?d=" + encodeURIComponent(packed), 160);
  html += "</div>";
  return html;
}

function hasLS(): boolean {
  try { localStorage.setItem("yai.t", "1"); localStorage.removeItem("yai.t"); return true; } catch (e) { return false; }
}

function renderReport(ctx: ViewCtx): string {
  var d = ctx.query.d || "";
  var text = d;
  try { text = decodeURIComponent(escape(atob(d))); } catch (e) { text = d; }
  return '<div class="screen"><div class="h1">Отчёт</div><pre>' + esc(text) + "</pre></div>";
}

function renderPlayer(ctx: ViewCtx): string {
  var title = ctx.query.title || t("player");
  var html = '<div class="screen"><div class="player-wrap"><video id="v" playsinline></video>';
  html += '<div class="osd" id="osd"' + (ctx.osd ? "" : ' style="display:none"') + ">";
  html += '<div class="h2">' + esc(title) + "</div>";
  if (ctx.proxyOn) html += '<div class="badge">' + t("proxyOn") + "</div>";
  html += '<div class="progress"><i id="bar"></i></div>';
  html += '<div' + fid("p-pause") + ' class="focusable btn" data-act="pause">❚❚</div>';
  html += '<div' + fid("p-rw") + ' class="focusable btn" data-act="rw">-10</div>';
  html += '<div' + fid("p-ff") + ' class="focusable btn" data-act="ff">+10</div>';
  html += '<div' + fid("p-audio") + ' class="focusable btn" data-act="audio">' + t("audio") + "</div>";
  html += '<div' + fid("p-sub") + ' class="focusable btn" data-act="subs">' + t("subtitles") + "</div>";
  html += '<div' + fid("p-asp") + ' class="focusable btn" data-act="aspect">' + t("aspect") + "</div>";
  html += '<div' + fid("p-info") + ' class="focusable btn" data-act="sinfo">' + t("streamInfo") + "</div>";
  html += '<div' + fid("p-retry") + ' class="focusable btn" data-act="retry-play">' + t("retryPlay") + "</div>";
  if (ctx.infoOpen) {
    var chid = ctx.query.chid || "";
    var nn2 = epgNowNext(chid, Date.now());
    html += '<div class="muted">' + t("now") + ": " + esc(nn2.now ? nn2.now.title : t("noProgram")) + " · " + t("next") + ": " + esc(nn2.next ? nn2.next.title : t("noProgram")) + "</div>";
  }
  if (ctx.playerError) html += '<div class="error-box">' + esc(ctx.playerError) + "</div>";
  html += "</div></div></div>";
  return html;
}

export function afterRender(ctx: ViewCtx, root: HTMLElement): void {
  if (ctx.screen === "player") startPlayer(ctx, root);
  else stopPlayer(ctx);
}

function startPlayer(ctx: ViewCtx, root: HTMLElement): void {
  var video = root.querySelector("#v") as HTMLVideoElement;
  if (!video) return;
  var url = ctx.query.url || "";
  if (location.protocol === "https:" && url.indexOf("http://") === 0) {
    url = proxyStreamUrl(url, ctx.state.token);
    ctx.proxyOn = true;
  }
  var caps = detectCaps(video);
  var kind = pickEngine(url, caps);
  var order: string[] = kind === "hls" ? ["hls", "native", "ts"] : kind === "ts" ? ["ts", "native", "hls"] : ["native", "hls", "ts"];
  var engineIdx = 0;
  function makeEngine(name: string): PlayerEngine {
    if (name === "hls") return new HlsEngine();
    if (name === "ts") return new TsEngine();
    return new NativeEngine();
  }
  engine = makeEngine(order[0]);
  engine.attach(video);
  var retry = createRetry(3);
  var tryLoad = function () {
    engine!.load(url).then(function () {
      engine!.play();
      var pos = ctx.state.positions[ctx.query.url || ""];
      if (pos && video.duration && pos < video.duration - 5) video.currentTime = pos;
    }).catch(function (err) {
      if (shouldRetry(retry.attempt, retry.max)) {
        var delay = nextRetryDelay(retry.attempt);
        retry.attempt++;
        retryTimer = window.setTimeout(tryLoad, delay);
      } else if (engineIdx < order.length - 1) {
        engineIdx++;
        retry.attempt = 0;
        if (engine) engine.destroy();
        engine = makeEngine(order[engineIdx]);
        engine.attach(video);
        tryLoad();
      } else {
        var code = err && err.message ? err.message : "ERR";
        if (String(code).indexOf("404") >= 0) ctx.playerError = t("stream404") + " (" + code + ")";
        else ctx.playerError = t("unsupported") + " (" + code + ")";
        var box = root.querySelector(".osd");
        if (box) box.insertAdjacentHTML("beforeend", '<div class="error-box">' + esc(ctx.playerError) + "</div>");
      }
    });
  };
  tryLoad();
  osdTimer = window.setTimeout(function () { ctx.osd = false; var o = root.querySelector("#osd") as HTMLElement; if (o) o.style.display = "none"; }, 5000);
  posTimer = window.setInterval(function () {
    if (!engine) return;
    var bar = root.querySelector("#bar") as HTMLElement;
    var d = engine.duration();
    if (bar && d) bar.style.width = Math.round(engine.currentTime() / d * 100) + "%";
    if (ctx.query.url) {
      ctx.state.positions[ctx.query.url] = engine.currentTime();
      saveState(ctx.state);
    }
  }, 1000);
}

export function stopPlayer(ctx: ViewCtx): void {
  if (retryTimer) { clearTimeout(retryTimer); retryTimer = null; }
  if (osdTimer) { clearTimeout(osdTimer); osdTimer = null; }
  if (posTimer) { clearInterval(posTimer); posTimer = null; }
  if (engine) { engine.destroy(); engine = null; }
  if (ctx.pairTimer) { clearInterval(ctx.pairTimer); ctx.pairTimer = null; }
}

export function playerCmd(cmd: string): void {
  if (!engine) return;
  if (cmd === "pause") engine.pause();
  if (cmd === "play") engine.play();
  if (cmd === "ff") engine.seek(10);
  if (cmd === "rw") engine.seek(-10);
  if (cmd === "ff30") engine.seek(30);
  if (cmd === "rw30") engine.seek(-30);
}

export async function loadM3uFromUrl(url: string): Promise<{ channels: any[]; epgUrl: string }> {
  var res = await fetch(url);
  if (!res.ok) throw new Error("playlist " + res.status);
  var text = await res.text();
  return parseM3u(text);
}

export async function loadXmltvFromUrl(url: string): Promise<void> {
  var res = await fetch(url);
  if (!res.ok) throw new Error("epg " + res.status);
  var buf = await res.arrayBuffer();
  var bytes = new Uint8Array(buf);
  var text: string;
  if (bytes.length > 2 && bytes[0] === 0x1f && bytes[1] === 0x8b) {
    var pako = await import("pako");
    text = pako.inflate(bytes, { toText: true });
  } else {
    text = new TextDecoder("utf-8").decode(bytes);
  }
  var list = parseXmltv(text);
  if (!list.length) throw new Error("xmltv empty");
  await epgPut(list, 0);
}

export async function bootEpgDemo(): Promise<void> {
  await epgPut(mockEpg(), 0);
}

export async function doLogin(login: string, password: string, state: AppState): Promise<void> {
  if (config.mock) {
    if (login && password && login !== "demo") {
      /* mock принимает любой непустой вход, demo/demo тоже */
    }
    if (!login || !password) throw new AccountApiError(401, "unauthorized");
    state.token = "mock-token";
    state.login = login;
    saveState(state);
    return;
  }
  var r = await apiCall("POST", "/v1/auth/login", { login: login.trim().toLowerCase(), password: password, device: { name: "Smart TV", kind: "tv" } });
  state.token = r.token;
  state.login = r.account && r.account.login;
  if (r.keys) {
    try {
      var dk = await unlockWithPassword(r.keys.keySalt, r.keys.wrappedByPassword, password);
      state.dataKeyB64 = b64u(dk);
    } catch (e) { state.dataKeyB64 = null; }
  }
  var sealed = await sealLocal(state.token || "");
  localStorage.setItem("yai.token.sealed", sealed);
  saveState(state);
}

export async function restoreToken(state: AppState): Promise<void> {
  try {
    var sealed = localStorage.getItem("yai.token.sealed");
    if (!sealed) return;
    var tok = await openLocal(sealed);
    if (tok) state.token = tok;
  } catch (e) { /* ignore */ }
}

export function makePairPin(): string {
  var n = Math.floor(100000 + Math.random() * 900000);
  return String(n);
}

export async function diagNetwork(): Promise<string> {
  var lines: string[] = [];
  try {
    var r = await fetch(config.apiUrl.replace(/\/+$/, "") + "/v1/sync?cursor=0&limit=1", { method: "GET" });
    lines.push("fetch worker: HTTP " + r.status);
  } catch (e: any) {
    lines.push("fetch worker: FAIL " + (e && e.message ? e.message : "network"));
  }
  try {
    localStorage.setItem("yai.rw", "ok");
    lines.push("localStorage rw: " + localStorage.getItem("yai.rw"));
  } catch (e2) {
    lines.push("localStorage rw: FAIL");
  }
  return lines.join("\n");
}

export async function diagMixed(): Promise<string> {
  try {
    await fetch("http://example.com/", { mode: "no-cors" });
    return "mixed content: request sent (браузер мог заблокировать)";
  } catch (e: any) {
    return "mixed content: FAIL " + (e && e.message ? e.message : "");
  }
}

export async function testPlay(kind: string): Promise<string> {
  var url = kind === "hls" ? "https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8"
    : kind === "ts" ? "https://cph-p2p-msl.akamaized.net/hls/live/2000341/test/master.m3u8"
    : "https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/BigBuckBunny.mp4";
  var v = document.createElement("video");
  v.muted = true;
  try {
    if (kind === "hls") {
      var eng = new HlsEngine();
      eng.attach(v);
      await eng.load(url);
      eng.destroy();
    } else {
      var n = new NativeEngine();
      n.attach(v);
      await n.load(url);
      n.destroy();
    }
    return kind.toUpperCase() + ": PASS";
  } catch (e: any) {
    return kind.toUpperCase() + ": FAIL " + (e && e.message ? e.message : "error");
  }
}

export function applyBigList(state: AppState): void {
  state.channels = bigPlaylist(10000);
}

export { AccountApiError, errorText, cacheClear };
