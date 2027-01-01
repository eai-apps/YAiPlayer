import { defineConfig } from "vite";
import legacy from "@vitejs/plugin-legacy";

/**
 * mpegts.js plays the first sound track of a channel and has no way to choose another. Here it is told to pass over
 * as many as window.__yaiAudio says. The build stops if the library changes and the place is no longer there.
 */
function soundChoice() {
  const place = /(\w+)=(\w+)\.common_pids\.adts_aac\|\|\2\.common_pids\.loas_aac\|\|\2\.common_pids\.ac3\|\|\2\.common_pids\.eac3\|\|\2\.common_pids\.opus\|\|\2\.common_pids\.mp3;if\((\w+)!==/;
  return {
    name: "yai-sound-choice",
    enforce: "pre" as const,
    apply: "build" as const,
    transform(code: string, id: string) {
      if (!/mpegts\.js[\\/]dist[\\/]mpegts\.js/.test(id)) return null;
      if (!place.test(code)) throw new Error("mpegts.js changed: the choice of the sound track is not applied");
      return {
        code: code.replace(place, (_m, has, pmt, type) => `${has}=${pmt}.common_pids.adts_aac||${pmt}.common_pids.loas_aac||${pmt}.common_pids.ac3||${pmt}.common_pids.eac3||${pmt}.common_pids.opus||${pmt}.common_pids.mp3||(${type}===3||${type}===4||${type}===15||${type}===17||${type}===129||${type}===135)&&(${pmt}.yaiSeen=(${pmt}.yaiSeen||0)+1)<=(self.__yaiAudio||0);if(${type}!==`),
        map: null
      };
    }
  };
}

export default defineConfig({
  base: "/tv/",
  plugins: [
    soundChoice(),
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
