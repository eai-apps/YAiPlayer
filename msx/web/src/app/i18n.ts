import { UK } from "./uk";

export type Lang = "ru" | "uk" | "en" | "de";
var cur: Lang = "ru";
/** The language of the television's own menu; anything we do not speak gets English. */
export function deviceLang(code?: string): Lang {
  var c = String(code || (typeof navigator !== "undefined" && (navigator.language || (navigator as any).userLanguage)) || "").slice(0, 2).toLowerCase();
  return c === "ru" || c === "uk" || c === "de" ? c : c === "be" || c === "kk" ? "ru" : c ? "en" : "ru";
}
export function setLang(l: Lang | "auto"): void { cur = l === "auto" ? deviceLang() : l; }
export function lang(): Lang { return cur; }
/** Inline strings: L("русский", "english", "deutsch"); Ukrainian comes from uk.ts, or from the fourth word. */
export function L(ru: string, en: string, de: string, uk?: string): string {
  return cur === "en" ? en : cur === "de" ? de : cur === "uk" ? uk || UK[ru] || ru : ru;
}
