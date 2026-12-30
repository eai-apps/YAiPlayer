/**
 * «Что нового» of this build. A spec keeps the version and the text in step
 * with package.json and desktop/release-notes.md (the update feeds).
 * A line starting with «- macOS» or «- Windows» is shown only there.
 */
export const RELEASE_NOTES_VERSION = '0.2.33';

export const RELEASE_NOTES = `Добавлено
- Вторая тема интерфейса «Kit»: Настройки → Оформление → Интерфейс. Источники, кабинет, избранное и история общие с обычной темой, видео играет тем же плеером.
- В Kit из «Избранного» каналы переключаются стрелками только по избранным.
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
