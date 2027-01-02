/** The name of a sound or subtitle language, in that language itself; streams write two or three letters. */
const NAMES: [string, string][] = [
  ["rus ru", "Русский"], ["ukr uk", "Українська"], ["eng en", "English"], ["deu ger de", "Deutsch"], ["fra fre fr", "Français"], ["spa es", "Español"], ["ita it", "Italiano"],
  ["por pt", "Português"], ["pol pl", "Polski"], ["tur tr", "Türkçe"], ["nld dut nl", "Nederlands"], ["ces cze cs", "Čeština"], ["slk slo sk", "Slovenčina"], ["hun hu", "Magyar"],
  ["ron rum ro", "Română"], ["bul bg", "Български"], ["srp sr", "Српски"], ["hrv hr", "Hrvatski"], ["ell gre el", "Ελληνικά"], ["lit lt li", "Lietuvių"], ["lav lv la", "Latviešu"],
  ["est et", "Eesti"], ["bel be", "Беларуская"], ["kaz kk", "Қазақша"], ["uzb uz", "Oʻzbekcha"], ["kat geo ka", "ქართული"], ["hye arm hy", "Հայերեն"], ["aze az", "Azərbaycanca"],
  ["heb he", "עברית"], ["ara ar", "العربية"], ["zho chi zh", "中文"], ["jpn ja", "日本語"], ["kor ko", "한국어"], ["hin hi", "हिन्दी"], ["swe sv", "Svenska"], ["nor no", "Norsk"],
  ["dan da", "Dansk"], ["fin fi", "Suomi"], ["qaa", "Original"]
];
export function langName(code: any): string {
  var c = String(code || "").trim().toLowerCase().split(/[-_]/)[0];
  if (!c || c === "und" || c === "mis" || c === "mul" || c === "zxx") return "";
  for (var i = 0; i < NAMES.length; i++) if ((" " + NAMES[i][0] + " ").indexOf(" " + c + " ") >= 0) return NAMES[i][1];
  return c.length <= 3 ? c.toUpperCase() : String(code);
}
/** AVPlay's description of a track is JSON text, and firmwares name the language differently. */
export function extraLang(extra: any): string {
  var x: any = {};
  try { x = JSON.parse(extra) || {}; } catch (e) { return ""; }
  return langName(x.language || x.track_lang || x.lang || x.Language);
}
