/** Service marks a provider puts in a show's name; hidden only where it is shown. */
const MARKS = /\[\s*(?:\d+\s*из\s*\d+|ua|uk|ru|s\d{1,3})\s*\]/gi;

/** "Гарри Поттер [02 из 08] [ua] [ru]", 2026 → "Гарри Поттер (2026)". */
export function showTitleLabel(title: string, year?: unknown): string {
    const clean =
        title.replace(MARKS, ' ').replace(/\s+/g, ' ').trim() || title.trim();
    const match = /^\s*((?:19|20)\d{2})/.exec(String(year ?? ''));
    return match && !clean.includes(match[1])
        ? `${clean} (${match[1]})`
        : clean;
}
