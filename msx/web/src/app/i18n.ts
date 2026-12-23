export type Lang = "ru" | "en" | "de";
var cur: Lang = "ru";
export function setLang(l: Lang): void { cur = l; }
export function lang(): Lang { return cur; }
/** Inline strings: L("русский", "english", "deutsch"). */
export function L(ru: string, en: string, de: string): string {
  return cur === "en" ? en : cur === "de" ? de : ru;
}
