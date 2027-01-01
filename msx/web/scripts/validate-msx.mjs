import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const startDir = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..", "..", "start");

function load(name) {
  return JSON.parse(fs.readFileSync(path.join(startDir, name), "utf8"));
}

const start = load("start.json");
const menu = load("menu.json");
const errors = [];
if (!start.name || !start.version || !start.parameter) errors.push("start.json missing name/version/parameter");
if (String(start.parameter).indexOf("menu:") !== 0 && String(start.parameter).indexOf("content:") !== 0) errors.push("parameter must start with menu: or content:");
if (!menu.menu || !menu.menu.length) errors.push("menu.json has no menu");
const items = (((menu.menu[0] || {}).data || {}).items) || [];
if (items.length !== 4) errors.push("menu needs 4 items, one row of the screen");
if (String(items[0].action || "").indexOf("link:") !== 0) errors.push("first item must be link:");
if (String(items[items.length - 1].action || "") !== "cleaning") errors.push("last item must be cleaning");
if (errors.length) {
  console.error(errors.join("\n"));
  process.exit(1);
}
console.log("msx json ok");
