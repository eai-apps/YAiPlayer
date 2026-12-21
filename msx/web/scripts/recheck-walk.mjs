import { chromium } from "playwright";

const browser = await chromium.launch();
const page = await browser.newPage({ viewport: { width: 1280, height: 720 } });
const log = [];
function ok(name, cond, extra) {
  log.push((cond ? "PASS " : "FAIL ") + name + (extra ? " " + extra : ""));
}

await page.goto("http://127.0.0.1:4173/tv/?e2e=1&mock=1");
await page.locator('[data-fid="login-guest"]').click();
ok("profiles", await page.locator(".h1", { hasText: "Кто смотрит?" }).count());
await page.locator('[data-fid="pf-guest"]').click();
ok("home focus", await page.locator(".is-focused").count());
for (const go of ["live", "epg", "vod", "settings"]) {
  await page.locator('[data-go="' + go + '"]').click();
  ok(go, await page.locator(".screen").count());
  ok(go + " focus", await page.locator(".is-focused").count());
}
await page.locator('[data-go="home"]').click();
await page.locator('[data-fid="go-search"]').click();
ok("search", await page.locator(".h1", { hasText: "Поиск" }).count());
await page.keyboard.press("Escape");
await page.locator('[data-fid="go-fav"]').click();
ok("favorites empty", await page.locator("text=Пока пусто").count());
await page.keyboard.press("Escape");
await page.locator('[data-fid="go-series"]').click();
ok("series", await page.locator("text=Сериал 1").count());
await page.keyboard.press("Escape");
await page.locator('[data-fid="go-add"]').click();
ok("add-source", await page.locator(".h1", { hasText: "Добавить источник" }).count());

const t0 = Date.now();
await page.goto("http://127.0.0.1:4173/tv/?e2e=1&mock=1&big=1");
await page.locator('[data-fid="login-guest"]').click();
await page.locator('[data-fid="pf-guest"]').click();
await page.locator('[data-go="live"]').click();
const t1 = Date.now();
const items = await page.locator("#virt .item").count();
ok("10k live open", items > 0 && items <= 12, "ms=" + (t1 - t0) + " vis=" + items);

await page.goto("http://127.0.0.1:4173/tv/?e2e=1&mock=1");
await page.locator('[data-fid="login-guest"]').click();
await page.locator('[data-fid="pf-guest"]').click();
await page.goto("http://127.0.0.1:4173/tv/?e2e=1&mock=1#/player?url=" + encodeURIComponent("http://127.0.0.1:4190/missing.ts") + "&title=Missing");
await page.waitForTimeout(8000);
ok("404 player message", (await page.locator(".error-box, .osd").innerText()).length > 0);

await page.goto("http://127.0.0.1:4173/tv/?e2e=1#/diag");
ok("diag", await page.locator(".h1", { hasText: "Диагностика" }).count());

console.log(log.join("\n"));
await browser.close();
if (log.some((l) => l.indexOf("FAIL") === 0)) process.exit(1);
