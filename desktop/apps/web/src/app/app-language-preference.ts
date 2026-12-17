import {
    Language,
    languageFromSystemLocale,
    normalizeAppLanguage,
} from '@iptvnator/shared/interfaces';

export const PREFERRED_LANGUAGE_STORAGE_KEY = 'iptvnator:preferred-language';

function systemLocale(): string {
    try {
        return typeof navigator === 'undefined' ? 'en' : navigator.language;
    } catch {
        return 'en';
    }
}

/** Saved choice wins. Otherwise the system language, then English. */
export function getInitialLanguage(): Language {
    try {
        const saved = localStorage.getItem(PREFERRED_LANGUAGE_STORAGE_KEY);
        if (saved && saved.trim()) {
            return normalizeAppLanguage(saved);
        }
    } catch {
        return languageFromSystemLocale(systemLocale());
    }
    return languageFromSystemLocale(systemLocale());
}

/** Mirror saved UI choices for the next cold start, including legacy aliases. */
export function rememberLanguage(language: Language): void {
    try {
        localStorage.setItem(PREFERRED_LANGUAGE_STORAGE_KEY, language);
    } catch {
        // Quota and privacy modes must not prevent a language switch.
    }
}
