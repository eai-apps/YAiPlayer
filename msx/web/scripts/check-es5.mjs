import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { createRequire } from "node:module";

const require = createRequire(import.meta.url);
const acorn = require("acorn");

const dist = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..", "dist");
if (!fs.existsSync(dist)) {
  console.error("dist missing, run npm run build first");
  process.exit(1);
}

function walk(dir, acc) {
  for (const name of fs.readdirSync(dir)) {
    const p = path.join(dir, name);
    const st = fs.statSync(p);
    if (st.isDirectory()) walk(p, acc);
    else if (name.endsWith(".js")) acc.push(p);
  }
  return acc;
}

const files = walk(dist, []).filter((f) => /legacy/i.test(f));
const targets = files.length ? files : walk(dist, []);
let bad = 0;
for (const file of targets) {
  const text = fs.readFileSync(file, "utf8");
  try {
    acorn.parse(text, { ecmaVersion: 5, sourceType: "script" });
  } catch (err) {
    console.error("ES5 check failed:", path.relative(dist, file), err.message);
    bad++;
  }
}
if (bad) process.exit(1);
const zlib = require("node:zlib");
let gzipTotal = 0;
const assets = path.join(dist, "tv", "assets");
if (fs.existsSync(assets)) {
  for (const name of fs.readdirSync(assets)) {
    if (!name.endsWith(".js")) continue;
    if (/legacy/i.test(name) && /index-legacy/i.test(name)) {
      gzipTotal += zlib.gzipSync(fs.readFileSync(path.join(assets, name))).length;
    }
  }
}
if (gzipTotal > 1.5 * 1024 * 1024) {
  console.error("main bundle gzip too large:", gzipTotal);
  process.exit(1);
}
console.log("check:es5 ok, files:", targets.length, "index-legacy gzip:", gzipTotal);
