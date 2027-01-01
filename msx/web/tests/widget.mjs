// The widget as a TV would run it: starts from its own files, takes a signed update, refuses a forged one, survives a broken one.
// npm run test:widget   (needs the built gateway, as tests/edge.mjs does)
import http from "node:http";
import fs from "node:fs";
import path from "node:path";
import { spawn, execFileSync } from "node:child_process";
import { createHash, webcrypto as wc } from "node:crypto";
import { chromium } from "playwright";

const kp = await wc.subtle.generateKey({ name: "ECDSA", namedCurve: "P-256" }, true, ["sign", "verify"]);
const u = (b) => Buffer.from(b).toString("base64url");
const HOME = "/tmp/wgt-test", DIST = path.resolve("dist/tv"), U = "http://127.0.0.1:4173/tv/";
const env = { ...process.env, WIDGET_KEY: u(await wc.subtle.exportKey("pkcs8", kp.privateKey)), WIDGET_PUB: u(await wc.subtle.exportKey("raw", kp.publicKey)), WIDGET_OUT: HOME, WIDGET_FROM: "http://127.0.0.1:4999/tv/ " + U, WIDGET_WAIT: "1500", VITE_GW: "http://127.0.0.1:4186", VITE_CF: "http://127.0.0.1:4173" };
execFileSync("npm", ["run", "build"], { env, stdio: "ignore" });
console.log(execFileSync("node", ["scripts/build-widget.mjs"], { env }).toString().trim().split("\n").pop());
const edge = spawn("node", ["tests/edge.mjs"], { stdio: "ignore" });
const mime = { ".html": "text/html", ".js": "text/javascript", ".json": "application/json", ".css": "text/css", ".png": "image/png" };
http.createServer((q, r) => {
  const p = q.url.split("?")[0]; let f = path.join(HOME, p === "/" ? "index.html" : p);
  if (p.includes("$WEBAPIS")) { r.writeHead(200, { "Content-Type": "text/javascript" }); r.end(globalThis.avplay ? FAKE : ""); return; }
  if (!fs.existsSync(f)) { r.writeHead(404); r.end(); return; }
  r.writeHead(200, { "Content-Type": mime[path.extname(f)] || "application/octet-stream" }); fs.createReadStream(f).pipe(r);
}).listen(4188, "127.0.0.1");
// Samsung's player, as its documentation describes it: states and calls, no picture
const FAKE = `window.__av=[];window.webapis={avplay:{open:function(u){__av.push("open "+u);this.t=0},setDisplayRect:function(){},setDisplayMethod:function(){},setListener:function(l){this.l=l},
prepareAsync:function(ok){setTimeout(ok,100)},play:function(){__av.push("play");var s=this;clearInterval(s.i);s.i=setInterval(function(){s.t+=250},250)},pause:function(){clearInterval(this.i)},stop:function(){__av.push("stop");clearInterval(this.i)},close:function(){__av.push("close")},
getCurrentTime:function(){return this.t},getDuration:function(){return 0},getTotalTrackInfo:function(){return []},getCurrentStreamInfo:function(){return []},seekTo:function(t){this.t=t}}};`;

const good = JSON.parse(fs.readFileSync(path.join(DIST, "widget.json"), "utf8")), first = JSON.parse(good.m);
const pieces = (b) => { const p = []; for (let i = 0; i < b.length; i += 262144) p.push(createHash("sha256").update(b.subarray(i, i + 262144)).digest()); return createHash("sha256").update(Buffer.concat(p)).digest("hex"); };
async function offer(seq, version, change = {}) {
  const m = JSON.parse(good.m); m.seq = seq; m.version = version;
  for (const [n, t] of Object.entries(change.files || {})) { const b = Buffer.from(t, "latin1"), h = pieces(b), at = "w-" + h.slice(0, 16) + path.extname(n); fs.writeFileSync(path.join(DIST, "assets", at), b); m.files[n] = { at, size: b.length, sha: h }; }
  const text = JSON.stringify(m), s = u(await wc.subtle.sign({ name: "ECDSA", hash: "SHA-256" }, kp.privateKey, Buffer.from(text)));
  fs.writeFileSync(path.join(DIST, "widget.json"), JSON.stringify({ m: change.forge ? text.replace(version, version + "1") : text, s }));
}
const b = await chromium.launch({ executablePath: process.env.PW_CHROME || undefined });
const UA = "Mozilla/5.0 (SMART-TV; LINUX; Tizen 6.5) AppleWebKit/537.36 (KHTML, like Gecko) 85.0.4183.93/6.5 TV Safari/537.36";
const ctx = await b.newContext({ viewport: { width: 1920, height: 1080 }, userAgent: UA });
const p = await ctx.newPage(); let errs = []; p.on("pageerror", (e) => errs.push(e.message));
let bad = 0;
const is = (what, a, want) => { const ok = JSON.stringify(a) === JSON.stringify(want); if (!ok) bad++; console.log(ok ? "ok  " : "FAIL", what, ok ? "" : JSON.stringify(a) + " != " + JSON.stringify(want)); };
const W = () => p.evaluate(() => window.YAI_W && [window.YAI_W.version, window.YAI_W.kept]);
const id = (i) => p.locator('[data-fid="' + i + '"]').last();
const open = async () => { await p.goto("http://127.0.0.1:4188/"); await p.waitForSelector("#app .f"); };
const own = first.version, S = first.seq;
await new Promise((r) => setTimeout(r, 1500));
try {
  await open(); await p.waitForTimeout(4000);
  is("starts from its own files", await W(), [own, false]);
  is("no errors", errs, []);
  await p.screenshot({ path: "/tmp/widget.png" });

  await offer(S + 10, "9.9.1", { forge: true }); await open(); await p.waitForTimeout(6000); await open();
  is("a list changed on the way is refused", await W(), [own, false]);

  await offer(S + 20, "9.9.2", { files: { "guide.js": "1" } });
  const m2 = JSON.parse(JSON.parse(fs.readFileSync(path.join(DIST, "widget.json"))).m).files["guide.js"]; fs.writeFileSync(path.join(DIST, "assets", m2.at), "2");
  await open(); await p.waitForTimeout(6000); await open();
  is("a file changed on the way is refused", await W(), [own, false]);

  await offer(S + 30, "9.9.3"); await open(); await p.waitForTimeout(7000);
  is("the running version is left alone", await W(), [own, false]);
  await open(); is("the next start is the new version", await W(), ["9.9.3", true]);
  await offer(S + 5, "9.0.0"); await p.waitForTimeout(6000); await open();
  is("an older one is not taken", await W(), ["9.9.3", true]);

  await p.waitForTimeout(10500); // it has proved itself
  errs = []; await offer(S + 40, "9.9.4", { files: { "app.js": "throw new Error('broken on purpose')" } });
  await open(); await p.waitForTimeout(6000);
  await p.goto("http://127.0.0.1:4188/"); await p.waitForTimeout(24000);
  is("a version that does not start is dropped by itself", await W(), [own, false]);
  await p.waitForTimeout(5000); await open();
  is("and is not fetched again", await W(), [own, false]);

  // sign in and play through Samsung's own player
  globalThis.avplay = true; errs = []; await open();
  const type = async (i, t) => { await id(i).click(); await p.waitForSelector(".kb"); await p.keyboard.type(t); await id("k-ok").click(); };
  await type("in-user", "demo"); await type("in-pass", "demo-pass"); await id("in-go").click();
  await id("pf-0").click(); await p.waitForSelector(".hero"); await id("h-play").click();
  await p.waitForTimeout(2500);
  const av = await p.evaluate(() => window.__av);
  is("the stream is opened by AVPlay, straight from the provider", /^open http:\/\/iptv\.test\//.test(av[0] || "") && av.includes("play"), true);
  is("the page lets its picture through", await p.evaluate(() => [document.documentElement.classList.contains("av"), getComputedStyle(document.querySelector(".player")).backgroundColor, getComputedStyle(document.querySelector("#app")).backgroundColor]), [true, "rgba(0, 0, 0, 0)", "rgba(0, 0, 0, 0)"]);
  const turn = (h) => p.evaluate((h) => { Object.defineProperty(document, "hidden", { value: h, configurable: true }); document.dispatchEvent(new Event("visibilitychange")); }, h);
  await turn(true); is("another app in front: the decoder is free", await p.evaluate(() => window.__av[window.__av.length - 1]), "close");
  await turn(false); await p.waitForTimeout(2000); is("back: plays again", await p.evaluate(() => window.__av[window.__av.length - 1]), "play");
  await p.keyboard.press("Escape"); await p.keyboard.press("Escape"); await p.keyboard.press("Escape"); await p.waitForTimeout(500);
  is("closed: the page is solid again", await p.evaluate(() => document.documentElement.classList.contains("av")), false);
  is("no errors in the player", errs, []);
} catch (e) { bad++; console.log("FAIL", e.message); await p.screenshot({ path: "/tmp/widget-fail.png" }); }
await b.close(); edge.kill();
console.log(bad ? bad + " failed" : "widget ok"); process.exit(bad ? 1 : 0);
