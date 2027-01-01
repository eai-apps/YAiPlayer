import { test, expect } from "@playwright/test";

const names = ["Radio Paradise", "Jazz Lounge", "Night Drive FM", "Classic Waves", "Chill Harbor", "Rock Planet", "Dance City", "Acoustic Room", "Synth Coast", "Morning Coffee", "Blue Note Live", "Retro Gold"];
const list = names.map((n, i) => ({ stationuuid: "s" + i, name: n, url: "http://127.0.0.1:4180/radio" + i + ".mp3", bitrate: 128 + (i % 3) * 64, country: ["Germany", "France", "Netherlands"][i % 3] }));

test.use({ locale: "uk-UA", viewport: { width: 1920, height: 1080 } });

test("radio: a genre, a station, the player below; the words follow the television", async ({ page }) => {
  await page.route(/api\.radio-browser\.info/, (r) => r.fulfill({ json: list, headers: { "access-control-allow-origin": "*" } }));
  await page.goto("/tv/");
  await expect(page.locator('[data-fid="in-skip"]')).toContainText("Продовжити без акаунта");
  await page.locator('[data-fid="in-skip"]').click();
  await page.locator('[data-fid="nav-radio"]').click();
  await expect(page.locator('[data-fid="gn-popular"]')).toContainText("Топ світу");
  await page.screenshot({ path: "test-results/shots/radio-genres.png" });
  await page.locator('[data-fid="gn-jazz"]').click();
  await page.locator('[data-fid="st-1"]').click();
  await expect(page.locator(".rb-n")).toHaveText("Jazz Lounge");
  await page.locator('[data-fid="rd-fav"]').click();
  await page.waitForTimeout(500);
  await page.screenshot({ path: "test-results/shots/radio-station.png" });
  await page.keyboard.press("Escape");
  await expect(page.locator('[data-fid="rf-0"]')).toContainText("Jazz Lounge");
  await expect(page.locator(".rb-n")).toHaveText("Jazz Lounge");
});
