import { defineConfig } from "vite";
import legacy from "@vitejs/plugin-legacy";

export default defineConfig({
  base: "/tv/",
  plugins: [
    legacy({
      targets: ["ie >= 11", "chrome >= 47"],
      additionalLegacyPolyfills: ["whatwg-fetch", "abortcontroller-polyfill/dist/abortcontroller-polyfill-only"],
      modernPolyfills: false,
      renderLegacyChunks: true
    })
  ],
  build: {
    outDir: "dist/tv",
    emptyOutDir: true,
    cssTarget: "chrome47",
    assetsInlineLimit: 0,
    rollupOptions: {
      output: {
        manualChunks: undefined
      }
    }
  },
  server: {
    port: 5173,
    strictPort: true
  },
  preview: {
    port: 4173,
    strictPort: true
  }
});
