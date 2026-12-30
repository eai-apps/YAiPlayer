/**
 * «Что нового» of this build. A spec keeps the version and the text in step
 * with package.json and desktop/release-notes.md (the update feeds).
 * A line starting with «- macOS» or «- Windows» is shown only there.
 */
export const RELEASE_NOTES_VERSION = '0.2.32';

export const RELEASE_NOTES = `Добавлено
- Сериалы Stalker-портала, записанные одной карточкой в фильмах, открываются по сезонам с обычными номерами серий.
Исправлено
- Серии таких сериалов на Stalker-портале снова запускаются.
`;

export function releaseNotesFor(
    notes: string,
    platform: NodeJS.Platform = process.platform
): string {
    const other = platform === 'darwin' ? '- Windows' : '- macOS';
    return notes
        .split('\n')
        .filter((line) => !line.startsWith(other))
        .join('\n');
}
