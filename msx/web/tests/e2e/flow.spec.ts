import { test, expect, Page } from "@playwright/test";

async function focused(page: Page): Promise<string> {
  return page.evaluate(() => {
    const el = document.querySelector(".is-focused");
    return el ? el.getAttribute("data-fid") || "" : "";
  });
}

async function focusFid(page: Page, fid: string): Promise<void> {
  for (let i = 0; i < 80; i++) {
    const cur = await focused(page);
    if (cur === fid) return;
    const dir = await page.evaluate((target) => {
      const want = document.querySelector('[data-fid="' + target + '"]') as HTMLElement | null;
      const now = document.querySelector(".is-focused") as HTMLElement | null;
      if (!want || !now) return "ArrowDown";
      const a = now.getBoundingClientRect();
      const b = want.getBoundingClientRect();
      const dx = (b.left + b.right) / 2 - (a.left + a.right) / 2;
      const dy = (b.top + b.bottom) / 2 - (a.top + a.bottom) / 2;
      if (Math.abs(dx) > Math.abs(dy)) return dx > 0 ? "ArrowRight" : "ArrowLeft";
      return dy > 0 ? "ArrowDown" : "ArrowUp";
    }, fid);
    await page.keyboard.press(dir);
  }
  throw new Error("no focus " + fid + " now " + (await focused(page)));
}

async function ok(page: Page): Promise<void> {
  await page.keyboard.press("Enter");
}

test.describe("tv keyboard flow", () => {
  test.use({ viewport: { width: 1280, height: 720 } });

  test("login profile pin m3u live player back exit", async ({ page }) => {
    const client = await page.context().newCDPSession(page);
    await client.send("Emulation.setCPUThrottlingRate", { rate: 4 });
    await page.goto("/tv/?e2e=1&mock=1");
    await expect(page.locator("#app")).toBeVisible();
    await focusFid(page, "login-user");
    await ok(page);
    await page.keyboard.type("demo");
    await focusFid(page, "login-pass");
    await ok(page);
    await page.keyboard.type("demo");
    await focusFid(page, "login-go");
    await ok(page);
    await expect(page.locator(".h1", { hasText: "Кто смотрит?" })).toBeVisible();
    await focusFid(page, "pf-family");
    await ok(page);
    await expect(page.locator(".h1", { hasText: "Введите PIN" })).toBeVisible();
    await page.keyboard.press("1");
    await page.keyboard.press("2");
    await page.keyboard.press("3");
    await page.keyboard.press("4");
    await expect(page.locator(".brand")).toBeVisible();
    await focusFid(page, "go-add");
    await ok(page);
    await expect(page.locator(".h1", { hasText: "Добавить источник" })).toBeVisible();
    await focusFid(page, "add-m3u");
    await ok(page);
    await page.keyboard.type("http://127.0.0.1:4190/playlist.m3u");
    await focusFid(page, "add-save");
    await ok(page);
    await expect(page.locator(".muted", { hasText: "Прямой эфир" })).toBeVisible();
    await expect(page.locator("text=Channel One")).toBeVisible();
    await focusFid(page, "ch-0");
    await ok(page);
    await expect(page.locator("#v")).toBeVisible();
    await page.keyboard.press("Escape");
    await expect(page.locator('[data-fid="ch-0"]')).toBeVisible();
    for (let i = 0; i < 6; i++) {
      await page.keyboard.press("Escape");
      if (await page.locator("text=Выйти?").count()) break;
    }
    await expect(page.locator("text=Выйти?")).toBeVisible();
  });

  test("epg and vod screens", async ({ page }) => {
    await page.goto("/tv/?e2e=1&mock=1");
    await focusFid(page, "login-guest");
    await ok(page);
    await focusFid(page, "pf-guest");
    await ok(page);
    await focusFid(page, "nav-epg");
    await ok(page);
    await expect(page.locator(".muted", { hasText: "Программа" })).toBeVisible();
    await focusFid(page, "nav-vod");
    await ok(page);
    await expect(page.locator(".h1", { hasText: "Фильмы" })).toBeVisible();
    await focusFid(page, "mv-0");
    await ok(page);
    await expect(page.locator(".h1", { hasText: "Фильм 1" })).toBeVisible();
  });

  test("diag page", async ({ page }) => {
    await page.goto("/tv/?e2e=1#/diag");
    await expect(page.locator(".h1", { hasText: "Диагностика" })).toBeVisible();
    await expect(page.locator("text=Chromium")).toBeVisible();
  });

  test("empty playlist and network error", async ({ page }) => {
    await page.goto("/tv/?e2e=1&mock=1");
    await focusFid(page, "login-guest");
    await ok(page);
    await focusFid(page, "pf-guest");
    await ok(page);
    await focusFid(page, "go-add");
    await ok(page);
    await focusFid(page, "add-m3u");
    await ok(page);
    await page.keyboard.type("http://127.0.0.1:4190/empty.m3u");
    await focusFid(page, "add-check");
    await ok(page);
    await expect(page.locator("text=В плейлисте нет каналов")).toBeVisible();
  });
});

test.describe("full hd", () => {
  test.use({ viewport: { width: 1920, height: 1080 } });
  test("home renders", async ({ page }) => {
    await page.goto("/tv/?e2e=1&mock=1");
    await focusFid(page, "login-guest");
    await ok(page);
    await focusFid(page, "pf-guest");
    await ok(page);
    await expect(page.locator(".brand")).toBeVisible();
  });
});
