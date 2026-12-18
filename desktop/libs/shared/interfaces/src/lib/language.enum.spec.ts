import {
    Language,
    languageFromSystemLocale,
    normalizeAppLanguage,
} from './language.enum';

describe('languageFromSystemLocale', () => {
    it.each([
        ['ru-RU', Language.RUSSIAN],
        ['ru', Language.RUSSIAN],
        ['de-DE', Language.GERMAN],
        ['de', Language.GERMAN],
        ['en-US', Language.ENGLISH],
        ['fr-FR', Language.ENGLISH],
        ['', Language.ENGLISH],
        [undefined, Language.ENGLISH],
    ])('maps %p to %s', (locale, expected) => {
        expect(languageFromSystemLocale(locale)).toBe(expected);
    });
});

describe('normalizeAppLanguage', () => {
    it.each([
        ['pt', Language.PORTUGUESE_BRAZIL],
        [' PT_br ', Language.PORTUGUESE_BRAZIL],
        ['pt-PT', Language.PORTUGUESE_PORTUGAL],
        ['pt_pt', Language.PORTUGUESE_PORTUGAL],
        ['de', Language.GERMAN],
        ['unsupported', Language.ENGLISH],
        [undefined, Language.ENGLISH],
    ])('normalizes saved language %p', (input, expected) => {
        expect(normalizeAppLanguage(input)).toBe(expected);
        expect(normalizeAppLanguage(expected)).toBe(expected);
    });
});
