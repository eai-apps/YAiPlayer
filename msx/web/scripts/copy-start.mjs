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
console.log("copied start files into dist");
