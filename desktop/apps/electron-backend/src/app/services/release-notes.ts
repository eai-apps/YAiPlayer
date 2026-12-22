/**
 * «Что нового» of this build. A spec keeps the version and the text in step
 * with package.json and desktop/release-notes.md (the update feeds).
 * A line starting with «- macOS» or «- Windows» is shown only there.
 */
export const RELEASE_NOTES_VERSION = '0.2.25';

export const RELEASE_NOTES = `Исправлено
- Окно «Что нового» показывает изменения именно этой версии.
- Канал, которому нужен запасной плеер, снова запускается при каждом заходе.
- Stalker: «Обновить Stalker-портал» показывает ход и результат и меняет дату каналов.
- Stalker: вместо неработающего «Из плейлиста» — «Обновить телегид от провайдера».
- Stalker: в окне обновления телепрограммы видно, когда она обновлялась.

Добавлено
- Ежедневное обновление: пункт «При запуске приложения».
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
