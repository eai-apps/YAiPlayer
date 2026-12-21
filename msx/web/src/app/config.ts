export interface AppConfig {
  apiUrl: string;
  siteUrl: string;
  tenant: string;
  mock: boolean;
  version: string;
  buildDate: string;
}

function env(name: string, fallback: string): string {
  var viteEnv = (import.meta as any).env || {};
  var v = viteEnv[name];
  if (typeof v === "string" && v.length) return v;
  return fallback;
}

export var config: AppConfig = {
  apiUrl: env("VITE_API_URL", "https://yaiplayer-api.yai-media-player.workers.dev"),
  siteUrl: env("VITE_SITE_URL", "https://yaiplayer.pages.dev"),
  tenant: "yai",
  mock: env("VITE_MOCK", "") === "1" || (typeof location !== "undefined" && /(?:\?|&)mock=1(?:&|$)/.test(location.search)),
  version: "0.1.0",
  buildDate: ""
};

export function applyBuildInfo(info: { version?: string; date?: string }): void {
  if (info.version) config.version = info.version;
  if (info.date) config.buildDate = info.date;
}
