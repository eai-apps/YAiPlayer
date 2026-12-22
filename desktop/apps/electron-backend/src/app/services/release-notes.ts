/**
 * «Что нового» of this build. A spec keeps the version and the text in step
 * with package.json and desktop/release-notes.md (the update feeds).
 * A line starting with «- macOS» or «- Windows» is shown only there.
 */
export const RELEASE_NOTES_VERSION = '0.2.27';

export const RELEASE_NOTES = `Исправлено
- Stalker: телепрограмма открытого канала загружается вся, какую отдаёт сервер, — вперёд и назад, в том числе из «Избранного» и «Недавних».
- Плейлисты: программа вперёд больше не обрезается на 7 днях — хранится всё, что даёт провайдер (чтобы увидеть, обновите телегид).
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
