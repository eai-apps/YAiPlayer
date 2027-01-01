/** Our page on its own Cloudflare address (or a developer's computer) has the account door next to it. */
var HOME = /^https:|^http:\/\/(127\.0\.0\.1|localhost):(4173|5173)$/;
var GW = String((import.meta as any).env.VITE_GW || "https://yairadio.duckdns.org:8445");
var CF = String((import.meta as any).env.VITE_CF || "https://yai-msx.pages.dev");

/** Set by the widget's loader (msx/widget): files lie next to the page, the guide worker comes as text. */
var W = typeof window === "undefined" ? null : (window as any).YAI_W;

export var config = {
  widget: !!W,
  /** Where our own files are. */
  base: W ? "" : "/tv/",
  guideWorker: function (): string {
    if (!W) return "/tv/guide-worker.js";
    return URL.createObjectURL(new Blob([W.guide], { type: "text/javascript" }));
  },
  /**
   * Doors to the account, in the order tried. On the plain http page (and in a widget) they are full https addresses,
   * so a password never travels in the open: first our server, then Cloudflare, which is often blocked in Russia.
   */
  doors: typeof location === "undefined" || HOME.test(location.protocol === "https:" ? "https:" : location.origin) ? ["/api"] : [GW + "/api", CF + "/api"],
  /** Stream gateway on our own server (msx/gateway). Fixed at build time: tickets must not go anywhere else. */
  /**
   * May video pass through our server? No (owner, 01.01.2027): a few hundred viewers would eat its traffic.
   * The tests build with it on, to keep the old ways checked.
   */
  video: String((import.meta as any).env.VITE_RELAY_VIDEO || "") === "1",
  gw: GW,
  /** Passing a picture or a playlist on without our server. */
  cf: typeof location === "undefined" || HOME.test(location.protocol === "https:" ? "https:" : location.origin) ? "/api" : CF + "/api",
  version: "0.2.0",
  buildDate: "",
  client: "yai/msx/2"
};
export function applyBuildInfo(info: { version?: string; date?: string }): void {
  if (info.version) config.version = info.version;
  if (info.date) config.buildDate = info.date;
}
export function isDemo(): boolean {
  return typeof location !== "undefined" && /[?&](mock|e2e)=1/.test(location.search);
}
