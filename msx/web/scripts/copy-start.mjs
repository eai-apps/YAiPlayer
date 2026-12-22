import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");
const dist = path.join(root, "dist");
const pubMsx = path.join(root, "public", "msx");
const outMsx = path.join(dist, "msx");
fs.mkdirSync(outMsx, { recursive: true });
if (fs.existsSync(pubMsx)) {
  for (const name of fs.readdirSync(pubMsx)) {
    fs.copyFileSync(path.join(pubMsx, name), path.join(outMsx, name));
  }
}
const headers = path.join(root, "public", "_headers");
if (fs.existsSync(headers)) fs.copyFileSync(headers, path.join(dist, "_headers"));
const build = path.join(root, "public", "build.json");
if (fs.existsSync(build)) fs.copyFileSync(build, path.join(dist, "build.json"));
// public/ lands in dist/tv; MSX files, /pair and _headers must sit at the site root.
const app = path.join(dist, "tv");
fs.rmSync(path.join(app, "msx"), { recursive: true, force: true });
fs.rmSync(path.join(app, "_headers"), { force: true });
if (fs.existsSync(path.join(app, "pair"))) {
  fs.rmSync(path.join(dist, "pair"), { recursive: true, force: true });
  fs.renameSync(path.join(app, "pair"), path.join(dist, "pair"));
}
if (fs.existsSync(build)) fs.copyFileSync(build, path.join(app, "build.json"));
fs.writeFileSync(path.join(dist, "_redirects"), "/ /tv/ 302\n");
console.log("copied start files into dist");
