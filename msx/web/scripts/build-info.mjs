import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");
const repoMsx = path.resolve(root, "..");
const verFile = path.join(root, "version.json");
const bump = process.argv.includes("--bump");

function readVer() {
  try { return JSON.parse(fs.readFileSync(verFile, "utf8")); } catch { return { n: 0 }; }
}

const ver = readVer();
if (bump) ver.n = (ver.n || 0) + 1;
if (!ver.n) ver.n = 1;
fs.writeFileSync(verFile, JSON.stringify(ver, null, 2));

const version = "0.1." + ver.n;
const date = new Date().toISOString();
const msxHost = process.env.MSX_HOST || process.env.VITE_MSX_HOST || "__MSX_HOST__";
const webHost = process.env.WEB_HOST || process.env.VITE_WEB_HOST || "__WEB_HOST__";

function subst(text) {
  return text.split("__MSX_HOST__").join(msxHost).split("__WEB_HOST__").join(webHost);
}

const startDir = path.join(repoMsx, "start");
const pubMsx = path.join(root, "public", "msx");
fs.mkdirSync(pubMsx, { recursive: true });
for (const name of ["start.json", "menu.json"]) {
  const src = fs.readFileSync(path.join(startDir, name), "utf8");
  const parsed = JSON.parse(src);
  if (name === "start.json") parsed.version = version;
  fs.writeFileSync(path.join(pubMsx, name), subst(JSON.stringify(parsed, null, 2)));
}
const logo = path.join(startDir, "msx-logo.png");
if (fs.existsSync(logo)) fs.copyFileSync(logo, path.join(pubMsx, "msx-logo.png"));

const dist = path.join(root, "dist");
fs.mkdirSync(dist, { recursive: true });
fs.writeFileSync(path.join(root, "public", "build.json"), JSON.stringify({ version, date, msxHost, webHost }, null, 2));
console.log("build-info", version, date);
