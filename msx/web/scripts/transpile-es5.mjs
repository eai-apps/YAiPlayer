import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { createRequire } from "node:module";

const require = createRequire(import.meta.url);
const babel = require("@babel/core");

const dist = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..", "dist", "tv", "assets");
if (!fs.existsSync(dist)) {
  console.error("dist/assets missing");
  process.exit(1);
}

const files = fs.readdirSync(dist).filter((n) => n.endsWith(".js") && /legacy/i.test(n));
for (const name of files) {
  const file = path.join(dist, name);
  const input = fs.readFileSync(file, "utf8");
  const out = babel.transformSync(input, {
    filename: file,
    babelrc: false,
    configFile: false,
    compact: true,
    comments: false,
    presets: [[require.resolve("@babel/preset-env"), { targets: { ie: "11" }, modules: false }]]
  });
  if (!out || !out.code) {
    console.error("babel failed", name);
    process.exit(1);
  }
  fs.writeFileSync(file, out.code);
  console.log("es5", name, out.code.length);
}

// the guide worker: one plain ES5 file, bundled separately because the legacy plugin does not touch workers
const { rolldown } = await import("rolldown");
const root = path.resolve(dist, "..", "..", "..");
const b = await rolldown({ input: path.join(root, "src", "worker", "guide.ts"), logLevel: "silent" });
const w = (await b.generate({ format: "iife", codeSplitting: false })).output[0].code;
const es5 = babel.transformSync(w, { babelrc: false, configFile: false, compact: true, comments: false, presets: [[require.resolve("@babel/preset-env"), { targets: { ie: "11" }, modules: false }]] }).code;
fs.writeFileSync(path.join(dist, "..", "guide-worker.js"), es5);
console.log("es5 guide-worker.js", es5.length);
