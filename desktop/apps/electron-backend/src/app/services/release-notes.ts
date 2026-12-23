/**
 * «Что нового» of this build. A spec keeps the version and the text in step
 * with package.json and desktop/release-notes.md (the update feeds).
 * A line starting with «- macOS» or «- Windows» is shown only there.
 */
export const RELEASE_NOTES_VERSION = '0.2.28';

export const RELEASE_NOTES = `Исправлено
- «Ежедневное обновление: выключено» — программа плейлиста больше не скачивается сама при запуске и открытии плейлиста. Сама загружается только новая, которой ещё нет.
- Выбор глубины телепрограммы в окне обновления теперь действительно применяется к загрузке.
Добавлено
- В окнах «Ежедневное обновление» и «Только телепрограмма»: назад 3 дня (по умолчанию), 7, 14 или как у провайдера; вперёд неделя (по умолчанию), всё или 3 дня.
- Для Stalker: программа назад — всё, что даёт оператор (по умолчанию), 3, 7 или 14 дней.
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
