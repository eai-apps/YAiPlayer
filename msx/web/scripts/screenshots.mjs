import { chromium } from "playwright";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const out = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..", "docs", "screens");
fs.mkdirSync(out, { recursive: true });

async function shot(page, name, size) {
  await page.setViewportSize(size);
  await page.waitForTimeout(250);
  await page.screenshot({ path: path.join(out, name + "-" + size.width + "x" + size.height + ".png"), fullPage: false });
}

async function guestHome(page) {
  await page.goto("http://127.0.0.1:4173/tv/?e2e=1&mock=1");
  await page.locator('[data-fid="login-guest"]').click();
  await page.locator('[data-fid="pf-guest"]').click();
}

const browser = await chromium.launch();
for (const size of [{ width: 1920, height: 1080 }, { width: 1280, height: 720 }]) {
  const page = await browser.newPage({ viewport: size });
  await page.goto("http://127.0.0.1:4173/tv/?e2e=1&mock=1");
  await shot(page, "login", size);
  await page.locator('[data-fid="login-guest"]').click();
  await shot(page, "profiles", size);
  await page.locator('[data-fid="pf-family"]').click();
  await shot(page, "pin", size);
  await guestHome(page);
  await shot(page, "home", size);
  await page.locator('[data-go="live"]').click();
  await shot(page, "live", size);
  await page.locator('[data-go="epg"]').click();
  await shot(page, "epg", size);
  await page.locator('[data-go="vod"]').click();
  await shot(page, "vod", size);
  await page.locator('[data-fid="mv-0"]').click();
  await shot(page, "movie", size);
  await guestHome(page);
  await page.locator('[data-fid="go-series"]').click();
  await shot(page, "series", size);
  await guestHome(page);
  await page.locator('[data-fid="go-search"]').click();
  await shot(page, "search", size);
  await guestHome(page);
  await page.locator('[data-fid="go-fav"]').click();
  await shot(page, "favorites", size);
  await guestHome(page);
  await page.locator('[data-fid="go-add"]').click();
  await shot(page, "add-source", size);
  await guestHome(page);
  await page.locator('[data-go="settings"]').click();
  await shot(page, "settings", size);
  await page.locator('[data-fid="ch-0"]').count();
  await page.goto("http://127.0.0.1:4173/tv/?e2e=1&mock=1");
  await page.locator('[data-fid="login-guest"]').click();
  await page.locator('[data-fid="pf-guest"]').click();
  await page.locator('[data-go="live"]').click();
  await page.locator('[data-fid="ch-0"]').click();
  await shot(page, "player", size);
  await page.goto("http://127.0.0.1:4173/tv/?e2e=1#/diag");
  await shot(page, "diag", size);
  await page.close();
}
await browser.close();
console.log("screenshots written", out);
