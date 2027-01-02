import { test, expect } from "@playwright/test";
test.use({ viewport: { width: 844, height: 390 }, hasTouch: true, isMobile: true });
const id = (p: any, i: string) => p.locator('[data-fid="' + i + '"]').last();
test.use({ actionTimeout: 8000 });
test("a phone can go back without a Back key, and no letter squares stand for channel icons", async ({ page }) => {
  await page.goto("/tv/");
  await id(page, "in-skip").click(); await id(page, "ns-add").click();
  await expect(page.locator(".tback")).toBeVisible();
  await page.locator('[data-fid="a-url"] input').fill("http://127.0.0.1:4180/list.m3u"); await id(page, "a-save").click();
  await expect(id(page, "c-0")).toBeVisible({ timeout: 20000 });
  await expect(page.locator(".ch-a").first()).toBeHidden();
  await page.screenshot({ path: "test-results/shots/phone-tv.png" });
  await id(page, "c-0").click();
  await expect(page.locator(".player")).toHaveCount(1);
  await page.screenshot({ path: "test-results/shots/phone-player.png" });
  for (let i = 0; i < 3 && await page.locator(".player").count(); i++) { await page.locator(".tback").click(); await page.waitForTimeout(200); }
  await expect(page.locator(".player")).toHaveCount(0);
});
