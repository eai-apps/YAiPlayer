// Show titles as they are shown. Matching and favourites keep the full name. As SeasonRecordTitle.kt (п.461).
var SEASON = /\[S\d{1,3}(?:E\d{1,4})?\]/i;
var SERVICE = /\s*\[\s*(?:\d{1,4}(?:\s*-\s*\d{1,4})?\s*(?:из|із|з|of)\s*\d{1,4}|[a-z]{2})\s*\]\s*/g;

/** «Гарри Поттер [02 из 08] [ua] [ru]» → «Гарри Поттер»; «[4K]» and «[EN]» tell copies apart and stay. */
export function label(name: string): string {
  if (name.indexOf("[") < 0) return name;
  var t = name.replace(SEASON.test(name) ? /\s*\[[^\]]*\]\s*/g : SERVICE, " ").replace(/\s+/g, " ").trim();
  return t || name;
}
export function sameShow(a: string, b: string): boolean { return label(a).toLowerCase() === label(b).toLowerCase(); }
export function year(v: string | undefined): string { var n = parseInt(v || "", 10); return n >= 1900 && n <= 2100 ? String(n) : ""; }
