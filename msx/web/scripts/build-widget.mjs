// The TV widget: dist/tv/widget/YAiPlayer.wgt (installed once) and the signed update it looks for:
// dist/tv/widget.json + dist/tv/assets/w-*. Signing key: env WIDGET_KEY (Cloudflare Pages secret); without it no update is made.
import fs from "node:fs";
import path from "node:path";
import zlib from "node:zlib";
import { createHash, webcrypto as wc } from "node:crypto";
import { createRequire } from "node:module";
import { fileURLToPath } from "node:url";
import { build } from "vite";
import { rolldown } from "rolldown";

const require = createRequire(import.meta.url), babel = require("@babel/core"), acorn = require("acorn");
const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), ".."), W = path.join(root, "..", "widget");
const dist = path.join(root, "dist", "tv"), tmp = path.join(root, "dist", ".widget"), out = process.env.WIDGET_OUT || path.join(root, "dist", ".wgt");
const info = JSON.parse(fs.readFileSync(path.join(root, "public", "build.json"), "utf8"));
const ver = JSON.parse(fs.readFileSync(path.join(root, "version.json"), "utf8")).n;
const pub = process.env.WIDGET_PUB || JSON.parse(fs.readFileSync(path.join(W, "key.json"), "utf8")).pub;
const from = (process.env.WIDGET_FROM || "https://yai-msx.pages.dev/tv/ http://yairadio.duckdns.org:8088/tv/").split(" ");
const seq = Number(process.env.WIDGET_SEQ) || Math.floor(Date.parse(info.date) / 1000);

const es5 = (code) => babel.transformSync(code, { babelrc: false, configFile: false, compact: true, comments: false, sourceType: "script", presets: [[require.resolve("@babel/preset-env"), { targets: { ie: "11" }, modules: false }]] }).code;
/** Plain ASCII: the loader turns bytes into text without a decoder, which old TVs do not have. */
const ascii = (s) => s.replace(/[^\x00-\x7e]/g, (c) => "\\u" + c.charCodeAt(0).toString(16).padStart(4, "0"));
const asciiCss = (s) => s.replace(/[^\x00-\x7e]/g, (c) => "\\" + c.charCodeAt(0).toString(16).padStart(6, "0"));
const check = (name, code) => { acorn.parse(code, { ecmaVersion: 5, sourceType: "script" }); if (/<\/script/i.test(code)) throw new Error(name + ": closing tag inside"); return code; };

await build({ root, configFile: false, base: "./", logLevel: "error", publicDir: false, build: { outDir: tmp, emptyOutDir: true, cssTarget: "chrome47", assetsInlineLimit: 0, modulePreload: false, minify: true, cssCodeSplit: false,
  rollupOptions: { input: path.join(root, "src", "main.ts"), output: { format: "iife", codeSplitting: false, entryFileNames: "app.js", assetFileNames: "f/[name][extname]" } } } });
const walk = (d) => fs.readdirSync(d, { withFileTypes: true }).flatMap((e) => e.isDirectory() ? walk(path.join(d, e.name)) : [path.join(d, e.name)]);
const made = walk(tmp), cssFile = made.find((f) => f.endsWith(".css"));
const files = {
  "app.js": check("app.js", ascii(es5(fs.readFileSync(path.join(tmp, "app.js"), "utf8")))),
  // the style stands in the page itself, so addresses count from there
  "app.css": asciiCss(fs.readFileSync(cssFile, "utf8")).replace(/url\((["']?)(?:\.\/)?(?:f\/)?([\w.-]+\.woff2?)\1\)/g, "url(f/$2)"),
  "guide.js": check("guide.js", ascii(fs.readFileSync(path.join(dist, "guide-worker.js"), "utf8")))
};
const b = await rolldown({ input: path.join(W, "loader.js"), logLevel: "silent", resolve: { modules: [path.join(root, "node_modules")] }, transform: { define: { "process.env.PUB": JSON.stringify(pub), "process.env.FROM": JSON.stringify(JSON.stringify(from)), "process.env.WAIT": JSON.stringify(process.env.WIDGET_WAIT || "20000") } } });
const loader = check("loader.js", ascii(es5((await b.generate({ format: "iife", codeSplitting: false })).output[0].code)));

// ---- the update ----
const sha = (x) => createHash("sha256").update(x).digest();
/** As loader.js hash(): pieces of 256 KB, then the pieces' hashes. */
const pieces = (buf) => { const p = []; for (let i = 0; i < buf.length; i += 262144) p.push(sha(buf.subarray(i, i + 262144))); return sha(Buffer.concat(p)).toString("hex"); };
if (process.env.WIDGET_KEY) {
  const m = { app: "yaiplayer-widget", loader: 1, seq, version: info.version, date: info.date, files: {} };
  for (const [name, text] of Object.entries(files)) {
    const buf = Buffer.from(text, "latin1"), h = pieces(buf), at = "w-" + h.slice(0, 16) + path.extname(name);
    fs.writeFileSync(path.join(dist, "assets", at), buf);
    m.files[name] = { at, size: buf.length, sha: h };
  }
  const key = await wc.subtle.importKey("pkcs8", Buffer.from(process.env.WIDGET_KEY, "base64url"), { name: "ECDSA", namedCurve: "P-256" }, false, ["sign"]);
  const text = JSON.stringify(m), sig = Buffer.from(await wc.subtle.sign({ name: "ECDSA", hash: "SHA-256" }, key, Buffer.from(text))).toString("base64url");
  const mine = await wc.subtle.importKey("raw", Buffer.from(pub, "base64url"), { name: "ECDSA", namedCurve: "P-256" }, false, ["verify"]);
  if (!await wc.subtle.verify({ name: "ECDSA", hash: "SHA-256" }, mine, Buffer.from(sig, "base64url"), Buffer.from(text))) throw new Error("WIDGET_KEY does not belong to widget/key.json");
  fs.writeFileSync(path.join(dist, "widget.json"), JSON.stringify({ m: text, s: sig }));
  console.log("widget update signed", info.version, seq);
} else console.log("widget update: no WIDGET_KEY, not made");

// ---- the package ----
fs.rmSync(out, { recursive: true, force: true });
fs.mkdirSync(path.join(out, "vendor"), { recursive: true });
fs.mkdirSync(path.join(out, "f"));
const w = (n, d) => fs.writeFileSync(path.join(out, n), d);
for (const [n, t] of Object.entries(files)) w(n, Buffer.from(t, "latin1"));
w("loader.js", loader);
w("own.json", JSON.stringify({ seq, version: info.version, date: info.date }));
for (const f of made.filter((f) => /\.woff2?$/.test(f))) fs.copyFileSync(f, path.join(out, "f", path.basename(f)));
fs.copyFileSync(path.join(root, "public", "vendor", "dash.js"), path.join(out, "vendor", "dash.js"));
fs.copyFileSync(path.join(root, "public", "msx-logo.png"), path.join(out, "msx-logo.png"));
fs.copyFileSync(path.join(W, "tizen", "icon.png"), path.join(out, "icon.png"));
const html = fs.readFileSync(path.join(W, "index.html"), "utf8");
w("index.html", html.replace('<script src="loader.js">', '<script src="$WEBAPIS/webapis/webapis.js"></script>\n<script src="loader.js">'));
w("config.xml", fs.readFileSync(path.join(W, "tizen", "config.xml"), "utf8").replace("__VERSION__", "1.0." + ver));

function zip(dir) {
  const crcT = Array.from({ length: 256 }, (_, n) => { for (let k = 0; k < 8; k++) n = n & 1 ? 0xedb88320 ^ (n >>> 1) : n >>> 1; return n >>> 0; });
  const crc = (d) => { let c = ~0; for (const x of d) c = crcT[(c ^ x) & 255] ^ (c >>> 8); return ~c >>> 0; };
  const parts = [], dirs = []; let at = 0;
  for (const f of walk(dir).sort()) {
    const name = Buffer.from(path.relative(dir, f).split(path.sep).join("/")), raw = fs.readFileSync(f), z = zlib.deflateRawSync(raw, { level: 9 });
    const h = Buffer.alloc(26); h.writeUInt16LE(20, 0); h.writeUInt16LE(0, 2); h.writeUInt16LE(8, 4); h.writeUInt16LE(0, 6); h.writeUInt16LE(0x5c21, 8);
    h.writeUInt32LE(crc(raw), 10); h.writeUInt32LE(z.length, 14); h.writeUInt32LE(raw.length, 18); h.writeUInt16LE(name.length, 22);
    const c = Buffer.alloc(46); c.writeUInt32LE(0x02014b50, 0); c.writeUInt16LE(20, 4); h.copy(c, 6); c.writeUInt32LE(at, 42);
    parts.push(Buffer.from([0x50, 0x4b, 3, 4]), h, name, z); dirs.push(c, name); at += 30 + name.length + z.length;
  }
  const d = Buffer.concat(dirs), e = Buffer.alloc(22); e.writeUInt32LE(0x06054b50, 0); e.writeUInt16LE(dirs.length / 2, 8); e.writeUInt16LE(dirs.length / 2, 10); e.writeUInt32LE(d.length, 12); e.writeUInt32LE(at, 16);
  return Buffer.concat([...parts, d, e]);
}
fs.mkdirSync(path.join(dist, "widget"), { recursive: true });
const wgt = zip(out);
fs.writeFileSync(path.join(dist, "widget", "YAiPlayer.wgt"), wgt);
// ---- the LG (webOS) package: the same player, an .ipk is an ar archive with two tar.gz inside ----
const LG = "com.yaiplayer.tv", lgVer = "1.0." + ver;
const appDir = "usr/palm/applications/" + LG + "/", own = walk(out).map((f) => path.relative(out, f).split(path.sep).join("/")).filter((n) => !["config.xml", "index.html", "icon.png"].includes(n));
const lgFiles = [
  ...own.map((n) => [appDir + n, fs.readFileSync(path.join(out, n))]),
  [appDir + "index.html", Buffer.from(html)],
  [appDir + "icon.png", fs.readFileSync(path.join(W, "webos", "icon.png"))],
  [appDir + "largeIcon.png", fs.readFileSync(path.join(W, "webos", "largeIcon.png"))],
  [appDir + "appinfo.json", Buffer.from(JSON.stringify({ id: LG, version: lgVer, vendor: "YAiPlayer", type: "web", main: "index.html", title: "YAiPlayer", icon: "icon.png", largeIcon: "largeIcon.png", iconColor: "#04060c", bgColor: "#04060c", resolution: "1920x1080", disableBackHistoryAPI: true }))],
  ["usr/palm/packages/" + LG + "/packageinfo.json", Buffer.from(JSON.stringify({ id: LG, version: lgVer, app: LG }))]
];
function targz(entries) {
  const blocks = [], seen = new Set();
  const add = (name, data, dir) => {
    const h = Buffer.alloc(512), oct = (v, at, len) => h.write(v.toString(8).padStart(len - 1, "0"), at, len - 1);
    if (Buffer.byteLength(name) > 99) throw new Error("name too long for the package: " + name);
    h.write(name, 0); oct(dir ? 0o755 : 0o644, 100, 8); oct(0, 108, 8); oct(0, 116, 8); oct(data.length, 124, 12); oct(seq, 136, 12);
    h.fill(" ", 148, 156); h.write(dir ? "5" : "0", 156); h.write("ustar\u000000", 257);
    oct(h.reduce((a, b) => a + b, 0), 148, 7); h[154] = 0;
    blocks.push(h, data, Buffer.alloc((512 - (data.length % 512)) % 512));
  };
  for (const [name, data] of entries) {
    const parts = name.split("/");
    for (let i = 1; i < parts.length; i++) { const d = parts.slice(0, i).join("/") + "/"; if (!seen.has(d)) { seen.add(d); add(d, Buffer.alloc(0), true); } }
    add(name, data, false);
  }
  blocks.push(Buffer.alloc(1024));
  return zlib.gzipSync(Buffer.concat(blocks), { level: 9 });
}
function ar(members) {
  const parts = [Buffer.from("!<arch>\n")];
  for (const [name, data] of members) {
    parts.push(Buffer.from(name.padEnd(16) + String(seq).padEnd(12) + "0".padEnd(6) + "0".padEnd(6) + "100644".padEnd(8) + String(data.length).padEnd(10) + "`\n"), data);
    if (data.length % 2) parts.push(Buffer.from("\n"));
  }
  return Buffer.concat(parts);
}
const control = ["Package: " + LG, "Version: " + lgVer, "Section: misc", "Priority: optional", "Architecture: all", "Installed-Size: " + lgFiles.reduce((a, f) => a + f[1].length, 0), "Maintainer: YAiPlayer", "Description: YAiPlayer", "webOS-Package-Format-Version: 2", "webOS-Packager-Version: x.y.x", ""].join("\n");
const ipk = ar([["debian-binary", Buffer.from("2.0\n")], ["control.tar.gz", targz([["control", Buffer.from(control)]])], ["data.tar.gz", targz(lgFiles)]]);
fs.writeFileSync(path.join(dist, "widget", "YAiPlayer.ipk"), ipk);
console.log("lg package", lgVer, "bytes", ipk.length);
fs.rmSync(tmp, { recursive: true, force: true });
if (!process.env.WIDGET_OUT) fs.rmSync(out, { recursive: true, force: true });
console.log("widget", "1.0." + ver, "bytes", wgt.length, "app.js", files["app.js"].length, "loader.js", loader.length);
