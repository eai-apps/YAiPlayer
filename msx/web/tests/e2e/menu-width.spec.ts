import { test, expect } from "@playwright/test";
for (const locale of ["ru-RU", "uk-UA", "de-DE", "en-US"]) {
  test.describe(locale, () => {
    test.use({ locale, viewport: { width: 1920, height: 1080 } });
    test("the open side menu shows every word whole", async ({ page }) => {
      await page.goto("/tv/");
      await page.locator('[data-fid="in-skip"]').click();
      await page.locator('[data-fid="nav-home"]').hover();
      await page.waitForTimeout(500);
      const cut = await page.evaluate(() => {
        const rail = document.querySelector(".rail")!.getBoundingClientRect();
        return Array.from(document.querySelectorAll(".tab-t")).filter((t) => t.getBoundingClientRect().right > rail.right - 8).map((t) => t.textContent);
      });
      expect(cut).toEqual([]);
      await page.screenshot({ path: "test-results/shots/menu-" + locale + ".png" });
    });
  });
}
