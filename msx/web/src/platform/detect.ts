export type PlatformName = "tizen" | "webos" | "androidtv" | "firetv" | "desktop" | "unknown";

export interface PlatformInfo {
  name: PlatformName;
  ua: string;
  chromium: number | null;
}

export function detectPlatform(ua?: string): PlatformInfo {
  var s = ua || (typeof navigator !== "undefined" ? navigator.userAgent : "");
  var lower = s.toLowerCase();
  var name: PlatformName = "desktop";
  if (lower.indexOf("tizen") >= 0) name = "tizen";
  else if (lower.indexOf("webos") >= 0 || lower.indexOf("web0s") >= 0) name = "webos";
  else if (lower.indexOf("aft") >= 0 || lower.indexOf("firetv") >= 0 || lower.indexOf("amazon") >= 0) name = "firetv";
  else if (lower.indexOf("android") >= 0 && (lower.indexOf("tv") >= 0 || lower.indexOf("aft") >= 0)) name = "androidtv";
  else if (lower.indexOf("android") >= 0) name = "androidtv";
  var chromium: number | null = null;
  var m = s.match(/Chrom(?:e|ium)\/(\d+)/);
  if (m) chromium = parseInt(m[1], 10);
  return { name: name, ua: s, chromium: chromium };
}
