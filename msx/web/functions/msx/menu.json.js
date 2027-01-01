// The MSX menu in the language of the television (the Accept-Language of its browser).
// Russian is the file itself; anything that fails gives the file as it is.
const WORDS = {
  uk: { "Диагностика": "Діагностика", "Сбросить кэш": "Скинути кеш" },
  de: { "Диагностика": "Diagnose", "Сбросить кэш": "Cache leeren" },
  en: { "Диагностика": "Diagnostics", "Сбросить кэш": "Clear cache" }
};

export function pick(header) {
  const l = String(header || "").trim().slice(0, 2).toLowerCase();
  if (!l || l === "ru" || l === "be" || l === "kk") return "ru";
  return WORDS[l] ? l : "en";
}
export function translate(text, lang) {
  const w = WORDS[lang];
  return w ? Object.keys(w).reduce((t, ru) => t.split('"' + ru + '"').join('"' + w[ru] + '"'), text) : text;
}

export async function onRequest(context) {
  const res = await context.next();
  if (!res.ok || context.request.method !== "GET") return res;
  const text = translate(await res.text(), pick(context.request.headers.get("Accept-Language")));
  return new Response(text, { headers: {
    "Content-Type": "application/json; charset=utf-8", "Cache-Control": "no-cache", "Vary": "Accept-Language",
    "Access-Control-Allow-Origin": "*", "Access-Control-Allow-Methods": "GET, OPTIONS", "Access-Control-Allow-Headers": "*"
  } });
}
