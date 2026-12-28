/**
 * «Что нового» of this build. A spec keeps the version and the text in step
 * with package.json and desktop/release-notes.md (the update feeds).
 * A line starting with «- macOS» or «- Windows» is shown only there.
 */
export const RELEASE_NOTES_VERSION = '0.2.31';

export const RELEASE_NOTES = `Добавлено
- Настройки обновления плейлиста и телепрограммы, заданные на сайте для источника, теперь применяются в приложении.
- В кабинете на сайте видно по открытому источнику: когда обновлялся, сколько каналов, фильмов и сериалов, что нового.
Исправлено
- При запуске обновляется только открытый источник, остальные в фоне не загружаются.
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
