# YAiPlayer Desktop — передача

Версия приложения: **0.1.0**. Идентификатор: `app.yai.player.desktop`. Ветка: `test/desktop`. Папка: `desktop/`.

## Что сделано

- В `desktop/` лежит исходный код IPTVnator (клон `4gray/iptvnator`, без `.git`), переименованный для пользователя в YAiPlayer.
- Имя в окнах, меню, заголовке и переводах — YAiPlayer. Тёмная тема по умолчанию: фон `#040E0B`, поверхности `#0E1513`, акцент `#52DBC8`.
- Шрифты Onest (текст) и Unbounded (заголовки и название) подключены через `@font-face` из `apps/web/src/assets/fonts/`.
- Иконки Windows (`.ico`, 16–256), macOS (`.icns`), PNG, фон `.dmg` и картинки NSIS собраны из `brand/logo.svg` с полями.
- Убраны кнопки доната, спонсорства, ссылки на GitHub, сайт и блог автора, пункт меню «проверить обновления». Автообновление с GitHub автора выключено (`YAI_ENABLE_UPSTREAM_UPDATES` не задаётся в собранном приложении).
- `LICENSE.md` не менялся. В установщик он кладётся как `LICENSE-IPTVnator-MIT.txt`: на macOS в `Contents/Resources`, на Windows рядом с exe.
- Сборка: `.github/workflows/desktop.yml`. Windows: NSIS и portable. macOS: DMG arm64 и x64, ad-hoc подпись electron-builder, без Apple ID и notarization. Успешная сборка ветки `test/desktop` публикует pre-release `desktop-beta-N`.
- Последний pre-release: https://github.com/eai-apps/YAiPlayer/releases/tag/desktop-beta-1 — версия **0.1.0**, коммит сборки `dd8a0ba1`. Прогон: https://github.com/eai-apps/YAiPlayer/actions/runs/49965352562. Файлы: `YAiPlayer-Desktop-0.1.0-win-x64.exe`, `YAiPlayer-Desktop-0.1.0-win-x64-portable.exe`, `YAiPlayer-Desktop-0.1.0-mac-arm64.dmg`, `YAiPlayer-Desktop-0.1.0-mac-x64.dmg`. Подписи и notarization нет.

## Как собрать и запустить локально

Нужны Node.js 24.22.1 (как в `.nvmrc` и в CI; на Node 22 падают юнит-тесты web) и pnpm 10.33.0. Из папки `desktop/`:

```bash
corepack enable
corepack prepare pnpm@10.33.0 --activate
pnpm install --frozen-lockfile
pnpm exec nx serve web
```

Десктопное окно:

```bash
pnpm exec nx serve electron-backend
```

Установщики собирает `nx run electron-backend:make`: прямой вызов electron-builder пакует исходники и не находит `main.js`. На своей системе, без подписи:

```bash
pnpm exec nx run electron-backend:build --configuration=production
pnpm exec nx run electron-backend:generate-builder-metadata
pnpm exec nx run web-backend:build
pnpm exec nx run web:build-hosted
pnpm exec nx run electron-backend:make --arch=x64 --publishPolicy=never
```

На macOS второй прогон затирает DMG, поэтому arm64 сохраняют отдельно и затем собирают x64, как в workflow.

Файлы появятся в `desktop/dist/executables/`:

- `YAiPlayer-Desktop-0.1.0-win-x64.exe`
- `YAiPlayer-Desktop-0.1.0-win-x64-portable.exe`
- `YAiPlayer-Desktop-0.1.0-mac-arm64.dmg`
- `YAiPlayer-Desktop-0.1.0-mac-x64.dmg`

Юнит-тесты:

```bash
pnpm exec nx test web --output-style=static
pnpm exec nx test electron-backend --output-style=static
```

## Скриншоты

Скриншоты главного окна, настроек и «О программе» в этом прогоне не сняты: сборка и запуск Electron с плейлистом на Linux здесь не доведены до окна. Проверка окон — на Windows и macOS у владельца.

## Оставшиеся совпадения grep

Команда: `grep -rIi -E "iptvnator|4gray|donat|sponsor|buymeacoffee|patreon" desktop` без `node_modules`, `LICENSE.md` и `NOTICE.md`.

Пользователь их не видит. Это внутренние имена:

- импорты и пакеты `@iptvnator/...`, имя зависимости `github:4gray/iptv-playlist-parser#v0.15.2-iptvnator.2`;
- переменные окружения сборки `IPTVNATOR_*` (не те, что написаны в настройках; видимые `YAI_ACCESS_TOKEN` и `YAI_MAX_PROVIDER_RESPONSE_MB` переименованы);
- схема CSP `iptvnator-artwork:`;
- каталоги вроде `tv-shell/.../org/tvshell/iptvnator` и файл `com.fourgray.iptvnator.metainfo.xml` (имя файла; в тексте имя приложения YAiPlayer);
- ключ перевода `SUPPORT_SPONSORS_HINT` (карточка поддержки из экрана «О программе» убрана);
- константы канала обновления `owner: '4gray'` в `libs/shared/interfaces/.../app-update-channel.util.ts` — юнит-тесты сверяют их, а собранное приложение запросы не отправляет;
- история в `CHANGELOG.md`, `tools/release/` и тексте сайта в `apps/website/` (сайт в установщик не входит).

Слово IPTVnator в интерфейсе, меню и заголовке заменено на YAiPlayer.

## Журнал

- Cursor, 17.12.2026: проверка записи в `eai-apps/YAiPlayer`, ветка `test/desktop` от `test/account-login`. Пустой push уже запустил чужие Build, Tests и WHATS_NEW check, потому что у `build.yml`, `tests.yml` и `whats-new-check.yml` нет фильтра путей.
- Cursor: копия IPTVnator в `desktop/`, бренд YAiPlayer, отключение чужого обновления и донатов, workflow `.github/workflows/desktop.yml`. Задача 2 (вход в аккаунт) не делалась.
- Cursor, 17.12.2026, 04:29 (Europe/Berlin): Desktop на `dd8a0ba1` зелёный. Опубликован pre-release `desktop-beta-1`. `gh release create` без `--target` ставит тег на `main`; тег перенесён на коммит сборки. Чужие workflow на push в `test/desktop` стартуют. Вне desktop упали Workers `yaiplayer-bot` и Android-тест Room migration (`junit:junit:4.13.2` не скачался). `telegram-bot` и `clients/` не менялись.

## Проверка в чате «Десктоп» (17.12.2026, Claude)

- Структура: в ветке test/desktop изменено только `desktop/` и `.github/workflows/desktop.yml`; `clients/`, `site-public/`, `tools/` и существующие workflows не тронуты.
- Android-бета не публиковалась: тег `beta` и его файлы без изменений (последнее обновление 14.12). На коммитах ветки стартовали Build, Tests, WHATS_NEW check (фильтра путей нет); Tests падает не из-за desktop (Room migration, не скачался junit:junit:4.13.2).
- Релиз desktop-beta-1: pre-release, четыре установщика с верными именами, LICENSE-IPTVnator-MIT.txt лежит в папке portable-сборки и в resources.
- Иконки: .ico 16–256, PNG, картинки установщика NSIS, фон DMG — наши, по центру.
- Найдено и исправлено: в окне «внешний плеер» была ссылка на wiki автора (github.com/4gray/iptvnator/wiki) — убрана.
- Не исправлено (список для следующего прохода): `app.setName('iptvnator')` в electron-backend/main.ts (имя папки данных); неиспользуемые строки переводов про GitHub и спонсоров (в интерфейсе не показываются); пункт «обновления» в настройках «О программе» остаётся в интерфейсе, хотя проверка выключена; визуальная проверка на Windows и Mac руками владельца ещё не сделана.
