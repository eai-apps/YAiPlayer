import { defineConfig } from "@playwright/test";

export default defineConfig({
  testDir: "tests/e2e",
  timeout: 90000,
  retries: 0,
  use: {
    baseURL: "http://127.0.0.1:4173",
    viewport: { width: 1280, height: 720 },
    headless: true
  },
  webServer: [
    {
      command: "node tests/mock-server.mjs",
      port: 4190,
      reuseExistingServer: true
    },
    {
      command: "npm run build && npm run preview",
      port: 4173,
      reuseExistingServer: true,
      timeout: 180000
    }
  ]
});
