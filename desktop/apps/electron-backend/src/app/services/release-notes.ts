/**
 * «Что нового» of this build. A spec keeps the version and the text in step
 * with package.json and desktop/release-notes.md (the update feeds).
 * A line starting with «- macOS» or «- Windows» is shown only there.
 */
export const RELEASE_NOTES_VERSION = '0.2.34';

export const RELEASE_NOTES = `Добавлено
- Каналы Stalker с прямой ссылкой играют и тогда, когда портал не выдаёт временную ссылку.
- В теме «Kit» сверху кнопка «Обычная тема».
- У сериалов в сетке показывается год.

Изменено
- В названиях сериалов больше нет пометок вида [02 из 08], [ua], [ru].

Исправлено
- Фильмы каталога не загружаются вместо сезонов, а сериал, которому портал сменил номер, находится по названию.
- Если каналы Stalker не загрузились, фильмы и сериалы всё равно обновляются.
- Повреждённый поисковый индекс пересобирается сам; после этого повторите обновление.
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
