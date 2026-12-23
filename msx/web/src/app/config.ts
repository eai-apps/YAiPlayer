export var config = {
  api: "/api",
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
