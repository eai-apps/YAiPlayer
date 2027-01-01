import { defineConfig } from "@playwright/test";
export default defineConfig({
  testDir: "tests/e2e", timeout: 90000, retries: 0, workers: 1,
  use: { baseURL: "http://127.0.0.1:4173", locale: "ru-RU", viewport: { width: 1280, height: 720 }, headless: true, launchOptions: process.env.PW_CHROME ? { executablePath: process.env.PW_CHROME } : {} },
  webServer: { command: "VITE_RELAY_VIDEO=1 VITE_GW=http://127.0.0.1:4186 VITE_CF=http://127.0.0.1:4173 npm run build && node tests/edge.mjs", url: "http://127.0.0.1:4173/tv/", reuseExistingServer: true, timeout: 180000 }
});
