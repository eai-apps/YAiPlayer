// The widget is installed once; the player inside it renews itself.
//  - Starts at once from what the TV has: the newest good copy, or the one it was installed with.
//  - Looks for a new version in the background and keeps it only if it carries our signature, so the servers it comes
//    through cannot slip in anything of their own. It is used from the next start on.
//  - A copy that fails to come up twice is thrown away for good and the previous one returns.
import { Sha256 } from "asmcrypto.js";
import { ec as EC } from "elliptic";

var LOADER = 1; // raise only when a bundle needs something new from this file; such a bundle needs a new installation
var PUB = process.env.PUB, FROM = JSON.parse(process.env.FROM), FILES = ["app.js", "app.css", "guide.js"];
var STORE = "yai.w", mem = {};

function get(k) { try { return localStorage.getItem(STORE + "." + k); } catch (e) { return mem[k] || null; } }
function put(k, v) { mem[k] = v; try { if (v === null) localStorage.removeItem(STORE + "." + k); else localStorage.setItem(STORE + "." + k, v); } catch (e) { /* full or closed */ } }

// ---- the kept copy ----
function base(done) {
  try {
    var r = indexedDB.open("yai-widget", 1);
    r.onupgradeneeded = function () { r.result.createObjectStore("b"); };
    r.onsuccess = function () { done(r.result); };
    r.onerror = r.onblocked = function () { done(null); };
  } catch (e) { done(null); }
}
function readCopy(done) {
  var over = false, end = function (v) { if (!over) { over = true; done(v); } };
  setTimeout(function () { end(null); }, 4000); // a stuck database must not keep the player from starting
  base(function (db) {
    if (!db) { end(null); return; }
    try {
      var q = db.transaction("b").objectStore("b").get("new");
      q.onsuccess = function () { db.close(); end(q.result || null); };
      q.onerror = function () { end(null); };
    } catch (e) { end(null); }
  });
}
function writeCopy(c, done) {
  base(function (db) {
    if (!db) { done(false); return; }
    try {
      var t = db.transaction("b", "readwrite");
      if (c) t.objectStore("b").put(c, "new"); else t.objectStore("b")["delete"]("new");
      t.oncomplete = function () { db.close(); done(true); };
      t.onerror = t.onabort = function () { done(false); };
    } catch (e) { done(false); }
  });
}

// ---- getting things ----
function ask(url, binary, ms, done) {
  var x = new XMLHttpRequest(), over = false, end = function (v) { if (!over) { over = true; done(v); } };
  try {
    x.open("GET", url, true);
    x.timeout = ms;
    if (binary) x.responseType = "arraybuffer";
    x.onload = function () { end((x.status === 200 || (x.status === 0 && url.indexOf(":") < 0)) ? (binary ? x.response : x.responseText) : null); };
    x.onerror = x.ontimeout = x.onabort = function () { end(null); };
    x.send();
  } catch (e) { end(null); }
}
function b64(s) { s = atob(s.replace(/-/g, "+").replace(/_/g, "/")); var o = new Uint8Array(s.length); for (var i = 0; i < s.length; i++) o[i] = s.charCodeAt(i); return o; }
function hex(b) { var s = ""; for (var i = 0; i < b.length; i++) s += (b[i] < 16 ? "0" : "") + b[i].toString(16); return s; }
function chars(b) { var s = ""; for (var i = 0; i < b.length; i += 8192) s += String.fromCharCode.apply(null, b.subarray(i, i + 8192)); return s; }

/** In pieces, so that a slow TV goes on playing meanwhile. */
function hash(bytes, done) {
  var parts = [], h, at = 0;
  // asm.js keeps one shared heap: the player's own encryption may run between two pieces, so each piece is hashed whole
  (function next() {
    h = new Sha256(); h.process(bytes.subarray(at, at + 262144)); parts.push(new Uint8Array(h.finish().result));
    at += 262144;
    if (at < bytes.length) { setTimeout(next, 30); return; }
    var all = new Uint8Array(parts.length * 32);
    for (var i = 0; i < parts.length; i++) all.set(parts[i], i * 32);
    done(hex(new Uint8Array(new Sha256().process(all).finish().result)));
  })();
}

/** The list of a version, or null if it is not ours. text: {"m": "<json>", "s": "<signature>"} */
function trusted(text) {
  try {
    var o = JSON.parse(text), n = new Uint8Array(o.m.length), i;
    for (i = 0; i < n.length; i++) { if (o.m.charCodeAt(i) > 126) return null; n[i] = o.m.charCodeAt(i); }
    var d = new Uint8Array(new Sha256().process(n).finish().result), s = b64(o.s);
    if (s.length !== 64) return null;
    var k = new EC("p256").keyFromPublic(hex(b64(PUB)), "hex");
    if (!k.verify(hex(d), { r: hex(s.subarray(0, 32)), s: hex(s.subarray(32)) })) return null;
    var m = JSON.parse(o.m);
    return m.app === "yaiplayer-widget" && typeof m.seq === "number" && m.files ? m : null;
  } catch (e) { return null; }
}

function look(now, n) {
  n = n || 0;
  if (n >= FROM.length) return;
  var other = function () { look(now, n + 1); };
  ask(FROM[n] + "widget.json?" + Math.floor(Date.now() / 60000), false, 20000, function (t) {
    var m = t && trusted(t);
    if (!m) { other(); return; }
    if (m.seq <= now || m.seq === Number(get("bad")) || m.loader > LOADER) return;
    var c = { seq: m.seq, version: m.version, date: m.date, files: {} }, i = 0;
    (function next() {
      var name = FILES[i++];
      if (!name) {
        writeCopy(c, function (ok) { if (ok) put("tries", null); });
        return;
      }
      var f = m.files[name];
      if (!f || !/^[\w.-]+$/.test(f.at)) return;
      ask(FROM[n] + "assets/" + f.at, true, 180000, function (b) {
        if (!b || b.byteLength !== f.size) { other(); return; }
        b = new Uint8Array(b);
        hash(b, function (h) { if (h !== f.sha) { other(); return; } c.files[name] = chars(b); next(); });
      });
    })();
  });
}

// ---- starting ----
function run(c, kept) {
  window.YAI_W = { version: c.version, date: c.date, guide: c.files["guide.js"], kept: kept, loader: LOADER };
  var css = document.createElement("style");
  css.appendChild(document.createTextNode(c.files["app.css"]));
  document.head.appendChild(css);
  if (kept) put("tries", String(c.seq) + ":" + (tries(c.seq) + 1));
  var failed = false, old = window.onerror;
  window.onerror = function () { failed = true; return old ? old.apply(this, arguments) : false; };
  var js = document.createElement("script");
  js.appendChild(document.createTextNode(c.files["app.js"]));
  document.body.appendChild(js);
  window.onerror = old;
  var drawn = function () { return !failed && !!document.querySelector("#app .f"); };
  if (kept && !drawn()) setTimeout(function () { if (!drawn()) location.reload(); }, 8000); // the second failure drops it
  if (kept) setTimeout(function () { if (drawn()) put("tries", null); }, 10000);
  setTimeout(function () { look(c.seq); }, Number(process.env.WAIT));
  setInterval(function () { look(c.seq); }, 6 * 3600000); // a TV that is never switched off
}
function tries(seq) { var p = (get("tries") || "").split(":"); return Number(p[0]) === seq ? Number(p[1]) || 0 : 0; }

function start() {
  ask("own.json", false, 5000, function (t) {
    var own = JSON.parse(t);
    readCopy(function (c) {
      if (c && (c.seq <= own.seq || tries(c.seq) >= 2)) {
        if (c.seq > own.seq) put("bad", String(c.seq));
        writeCopy(null, function () { /* gone */ });
        c = null;
      }
      if (c) { run(c, true); return; }
      own.files = {};
      var i = 0;
      (function next() {
        var name = FILES[i++];
        if (!name) { run(own, false); return; }
        ask(name, false, 20000, function (x) { own.files[name] = x || ""; next(); });
      })();
    });
  });
}
if (document.body) start(); else document.addEventListener("DOMContentLoaded", start);
