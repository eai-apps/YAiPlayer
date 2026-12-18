# YAiPlayer Desktop — передача

Версия приложения: **0.2.0**. Идентификатор: `app.yai.player.desktop`. Ветка: `test/desktop`. Папка: `desktop/`. Ожидаемый pre-release этой сборки: **desktop-beta-5** (последний опубликованный тег — desktop-beta-4; номер ставит workflow).

## Что сделано

- В `desktop/` лежит исходный код IPTVnator (клон `4gray/iptvnator`, без `.git`), переименованный для пользователя в YAiPlayer.
- Имя в окнах, меню, заголовке и переводах — YAiPlayer. Тёмная тема по умолчанию: фон `#040E0B`, поверхности `#0E1513`, акцент `#52DBC8`.
- Шрифты Onest (текст) и Unbounded (заголовки и название) подключены через `@font-face` из `apps/web/src/assets/fonts/`.
- Иконки Windows (`.ico`, 16–256), macOS (`.icns`), PNG, фон `.dmg` и картинки NSIS собраны из `brand/logo.svg` с полями.
- Убраны кнопки доната, спонсорства, ссылки на GitHub, сайт и блог автора. `YAI_ENABLE_UPSTREAM_UPDATES` больше нигде не читается: лента `4gray/iptvnator` удалена. Обновления идут только с постоянной ленты `desktop-latest`.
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
- ключи `SUPPORT_*`, `GITHUB_*`, `BUY_ME_A_COFFEE_*`, `LINK_GITHUB_*` удалены из всех файлов i18n;
- константы `owner: '4gray'` из ленты обновлений удалены. Запросы к репозиторию автора приложение не отправляет;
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
- Визуальная проверка на Windows и Mac руками владельца ещё не сделана.

## Задание 17.12.2026: обновление, язык, Stalker, бренд, постоянная ссылка

Версия в «О программе» и в `latest.yml`: **0.1.1**. Тег архива: **desktop-beta-4**. Постоянный тег: **desktop-latest** (на коммите сборки, не на `main`). `desktop-beta-3` собрал установщики 0.1.1, но `latest-mac.yml` склеил два манифеста и продублировал файлы. Сборка desktop-beta-4 пишет `latest-mac.yml` заново по sha512 самих zip.

1. **Сделано.** Windows: electron-updater, провайдер generic, лента `https://github.com/eai-apps/YAiPlayer/releases/download/desktop-latest`, канал `latest`, скачивание само, проверка при запуске (если в настройках не выключено) и каждые 4 часа. Кнопка «Обновить и перезапустить» / «Update and restart». «Проверить обновления» в «О программе». Ссылок на GitHub в этих экранах нет. Mac: electron-updater не используется. Две проверки кода `MacUpdater` (electron-builder 26.0.12): установка идёт через Squirrel.Mac (`Electron.autoUpdater`), обхода подписи нет, флаг `verifyUpdateCodeSignature` есть только у NSIS. Ad-hoc (`identity: "-"`) Squirrel.Mac не принимает. Свой путь: `MacZipUpdater` качает zip из `latest-mac.yml`, сверяет sha512 (base64), после выхода скрипт `yai-apply-update.sh` заменяет `.app` в «Программах», делает `xattr -dr com.apple.quarantine` и открывает снова. Код ленты 4gray (owner, репозитории, страницы релизов) удалён. `YAI_ENABLE_UPSTREAM_UPDATES` не включает её обратно.
2. **Сделано.** Первый запуск: `ru` → русский, `de` → немецкий (перевод полный, ключи совпадают с английским), иначе английский. Сохранённый язык в `iptvnator:preferred-language` и в настройках важнее. Пустых ключей в `ru.json` не было. Тёмная тема при первом запуске и если тема не сохранена, независимо от системы.
3. **Сделано.** Форма Stalker: название, URL, MAC, логин, пароль, переключатель «Генерировать серийный номер и ID из MAC» (включён), серийный номер, ID устройства, ID 2. Кнопки «Сгенерировать MAC» (`00:1A:79`) и «Надёжный MAC» (`59:41:49`). Серийник — первые 13 символов MD5(MAC), device id — SHA-256(MAC), device id 2 — SHA-256(серийника). Пустой MAC при сохранении заменяется надёжным. Подписи на русском и английском. Юнит-тесты `yai-stalker-device.spec.ts` проходят. Тесты формы на идентичность проходят; полный файл формы на этой машине упирается в память и в CI не добавлен.
4. **Сделано.** `app.setName('YAiPlayer')`. До первого `userData` папка `iptvnator` копируется в `YAiPlayer`, если новой ещё нет; старая папка не удаляется, маркер `.migrated-from-iptvnator`. Из «О программе» и всех i18n убраны строки автора, GitHub и спонсоров. Ссылка на wiki автора не возвращалась.
5. **Сделано в workflow, проверяется зелёной сборкой.** Архив `desktop-beta-N` по-прежнему с четырьмя установщиками, в имени которых есть версия. Дополнительно pre-release `desktop-latest`: `YAiPlayer-Desktop-win-x64.exe`, `YAiPlayer-Desktop-win-x64-portable.exe`, `YAiPlayer-Desktop-mac-arm64.dmg`, `YAiPlayer-Desktop-mac-x64.dmg`, zip и blockmap обеих платформ, `latest.yml`, `latest-mac.yml` (arm64 и x64 в одном файле). Старый `desktop-latest` удаляется и создаётся заново на `github.sha`, лишних файлов не остаётся. Сайт и Worker не менялись.

## Проверка задачи 1б (17.12.2026, чат Десктоп, Claude)

- desktop-beta-4 (0.1.1): сборка зелёная, 4 установщика в архиве, desktop-latest содержит файлы без версии, latest.yml и latest-mac.yml; sha512 в latest.yml совпадает с реальным файлом. Android-бета не тронута (тег beta прежний).
- Генерация MAC и серийника/ID совпадает с Android (StalkerDeviceDerivation.kt): префиксы 00:1A:79 и 59:41:49, serial = 13 символов MD5, deviceId = SHA-256 MAC, deviceId2 = SHA-256 serial.
- Язык по системе (ru/de/en) и тёмная тема по умолчанию подтверждены в коде.
- Исправлено в 0.1.2 (Mac-обновление, потому что скрипт мог удалить приложение и не вернуть): резервная копия .app и откат при любой ошибке, лог update.log рядом с zip, zip удаляется после успеха, нет подмены архитектуры (arm64/x64). Версия поднята до 0.1.2, чтобы проверить обновление с 0.1.1 на Windows.
- Не проверено руками: обновление на Windows (0.1.1 → 0.1.2), замена .app на Mac (нужен Mac), первый запуск на русской системе. Portable-версия Windows сама не обновляется (особенность portable, не баг).

## Этап 1: аккаунт и синхронизация (17.12.2026)

Версия **0.2.0**. Архив сборки: **desktop-beta-5**. Боевой API и Cloudflare не вызывались. Интеграционный тест шёл против локального worker yai-cloud (временная база). В CI этот тест пропускается: нет `YAI_CLOUD_ROOT`.

1. **Сделано.** Клиент API в main-процессе (`desktop/apps/electron-backend/src/app/account/`): база `https://yaiplayer-api.yai-media-player.workers.dev`, заголовок `X-YAi-Client: yai/desktop/0.2.0`, устройство `YAiPlayer Desktop (Windows)` или `(Mac)`, `kind: "web"`. При сетевой ошибке тот же запрос идёт через ретрансляторы 1→2→3 с проверкой SHA-256 сертификата; удачный запоминается на 30 минут. Ответ HTTP (в том числе 401) на ретранслятор не уходит. Токен и ключ данных пишутся через Electron `safeStorage`. Если шифрование диска недоступно, они остаются только в памяти и на диск в открытом виде не попадают.
2. **Сделано.** AES-256-GCM, PBKDF2-SHA256 310 000, код восстановления, секрет записи, ECDH P-256 и HKDF `yai-key-transfer-v1` совпадают с `site/src/keys.js`. Юнит-тест гоняет шифр десктопа и `keys.reference.mjs` в обе стороны. Восстановление пароля как на сайте: `POST /v1/auth/recover` без новых ключей, затем `PUT /v1/keys` с обёрткой того же ключа данных.
3. **Сделано.** Экран «Аккаунт» в настройках и в диалоге «Добавить источник»: вход, регистрация (код восстановления один раз), вход по коду и QR (`/v1/pair/start`, опрос `/v1/pair/poll` раз в 3 с), разблокировка кодом, выход. Выход стирает токен, ключ и связи синхронизации; плейлисты на диске остаются. Тексты en/ru/de. Коды ошибок сервера переводятся во фразы. Окно Electron на этой машине не открывалось.
4. **Сделано.** Запись `kind: "source"` как в SourceRecords.kt. Сопоставление через PlaylistsService, действия ngrx и PlaylistDeleteActionService. Конфликт: новее по `updatedAt`, одна повторная отправка с `baseRev` сервера. Удаление — `deleted: true`. Синхронизация при старте сессии, через 5 с после изменения плейлиста или избранного и раз в 6 часов. Запись, только что применённая с сервера, в том же проходе назад не отправляется.
5. **Сделано.** Одна запись `kind: "favorite"` на профиль и источник, поля как в AccountFavorites.kt. Xtream и Stalker сопоставляются по id провайдера, M3U — по tvg-id, иначе по имени. Избранное канала, которого ещё нет в загруженном списке, ждёт и применяется после загрузки. Серия Xtream (EPISODE) остаётся в ожидании: локальный снимок избранного не хранит сезон и номер серии.
6. **Сделано с ограничением.** `GET/POST/PATCH/DELETE /v1/profiles`. Главный профиль аккаунта всегда связан с локальным Default. Дополнительные профили создаются в IPTVnator только когда их ProfilesRuntime в состоянии `ready` (свой сервер профилей). Пока его нет, избранное чужого профиля в Default не сливается, связь хранится локально как `account:<id сервера>`.
7. **Сделано.** Самохостинг IPTVnator скрыт: раздел и пункт поиска требуют возможность `self-host-sync`, она выключена; полоса статуса и баннер оболочки обёрнуты в `@if (false)`. Код компонентов не удалён.

## Проверка этапа 1 аккаунта (17.12.2026, чат Десктоп, Claude Опус)

- desktop-beta-5 (0.2.0): сборка зелёная (Windows и Mac), desktop-latest обновлён (latest.yml и latest-mac.yml = 0.2.0). Изменения только в desktop/. Android-бета не тронута.
- Шифрование совпадает с site/src/keys.js и AccountCrypto.kt (PBKDF2 310 000, AES-GCM, HKDF «yai-key-transfer-v1», нормализация кода восстановления).
- Выход стирает только данные аккаунта (сессию), локальные источники остаются; повторный вход сопоставляет источники по содержимому, без дублей.
- Токен и ключ данных — через safeStorage; если шифрование ОС недоступно — только в памяти, на диск в открытом виде не пишутся.
- ИСПРАВЛЕНО в 0.2.1 (серьёзно): ретранслятор проверял закреплённый сертификат уже ПОСЛЕ отправки запроса, то есть токен и пароль могли уйти подставному серверу. Теперь проверка сразу после TLS-рукопожатия, до первого байта запроса (как TrustManager в Android). Тест: сервер с чужим сертификатом не получает ни одного запроса.
- Не сделано: серия Xtream (EPISODE) в избранном ждёт — локальный снимок не хранит сезон/номер. Ручная проверка входа, регистрации и QR — за владельцем.

## Чёрный экран 0.2.0 (17.12.2026 23:40, чат Десктоп, Claude Опус)

- Симптом у владельца (Windows): после обновления по воздуху на 0.2.0 окно пустое.
- Причина (воспроизведено: сборка 0.2.0 запущена под Xvfb): `Cannot find module './apps_electron-backend_src_app_account_ipc_ts.js'`. main.ts делал `await import('./app/account/ipc.js')`, webpack вынес его в отдельный файл, а упаковка (apps/electron-backend/project.json, filter: main.app.js, deferred-events.js) этот файл не берёт. Ошибка останавливала весь bootstrapAppEvents → окно без интерфейса.
- Исправлено в 0.2.2: статический импорт registerYaiAccount и qrcode (никаких отдельных кусков), регистрация аккаунта в try/catch — аккаунт больше не может помешать запуску плеера.
- Важно: 0.2.0 и 0.2.1 (та же ошибка) сами не обновятся — автообновление запускается после места падения. Их нужно один раз переустановить вручную с постоянной ссылки.
- Правило на будущее: в electron-backend никаких `import()` без добавления файла в filter project.json; лучше добавить в CI запуск собранного приложения (дымовой тест под Xvfb).

## Установщик и «О программе» (17.12.2026 23:55, чат Десктоп, Claude Опус) — в 0.2.2

- Windows: значок на рабочем столе всегда (`createDesktopShortcut: always`), ярлык в «Пуске»; иконка встраивается в YAiPlayer.exe (`signAndEditExecutable: true`, `win.icon` = favicon.ico) — раньше exe был со значком Electron.
- Установщик (build-resources/installer.nsh, RU/EN): первая страница — что за плеер, что умеет, аккаунт через сайт yaiplayer.pages.dev, приложения для Android TV/телефона и пульт; последняя — как войти (Настройки → Аккаунт, логин/пароль или QR), бот @YAiPlayer_App_bot, канал @YAiPlayer, чат @YAiPlayer_Chat, кнопка «Открыть сайт».
- «Настройки → О приложении»: блок «О YAiPlayer» (описание, аккаунт, приложения ТВ/телефон, пульт) и кнопки: сайт, Telegram-канал, чат, бот для скачивания (ru/en/de).
- 18.12 00:50: 0.2.2 = desktop-beta-6. Запуск собранного приложения под Xvfb: окно открывается, интерфейс YAiPlayer (тёмная тема), `window.electron.yaiAccount` присутствует, «Cannot find module» нет. Ошибка «sources could not be loaded» в тесте ожидаема: база (нативный модуль) собрана под Windows. Проверка тестов реестра поиска настроек: блок «yai-info» добавлен в реестр.

## 0.2.3 — синхронизация по профилям, каналы из аккаунта, вид аккаунта (18.12.2026 02:15, чат Десктоп, Claude Опус)

Найдено у владельца на Windows и Mac 0.2.2 (одинаково):
- Плейлисты M3U из аккаунта создавались пустыми (без каналов); Stalker-портал без проверки адреса (фильмы «недоступны на этом сервере»); каждое добавление из аккаунта открывало источник (экран прыгал).
- Список каналов на четверть окна: при ребрендинге из workspace-shell убран баннер сервера, `main` попадал в строку `auto` сетки. Исправлено `grid-row: 2` (воспроизведено и проверено запуском приложения).
- ОПАСНО в 0.2.2: после входа ack ставил ссылкам пустой отпечаток, вторая синхронизация отправляла записи обратно с главным профилем (сервер разрешает менять profile_id). По сайту у владельца все 4 источника в ★ sly; профили Edem/Play с галочкой «Видит плейлисты главного», kino/stalker пустые — переноса, похоже, не было (спрошено у владельца, были ли в kino/stalker свои источники).
- Избранное новых источников терялось (op без localSourceId), а позже могло уйти пустым списком.

Сделано в 0.2.3:
- sync.ts: у каждой ссылки profileId владельца; запись никогда не меняет профиль при синхронизации, только явным «переместить»; новые локальные источники — в активный профиль; ack берёт rev/отпечаток/профиль из pendingSources; первая локальная нормализация (адрес портала после проверки) принимается без отправки (`fresh`); старые ссылки без профиля → один полный pull; пустой список избранного не заменяет непустой.
- Модель профилей как на сайте/ТВ: профиль = свои источники + источники главного при `shareSources`. Фильтр в m3u-state (`setAccountProfileFilter`, `selectAllPlaylistsMeta` показывает активный профиль; `selectEveryPlaylistMeta` — все).
- Рендерер: `yai-source-materializer.ts` — M3U скачивается с каналами, Stalker проходит StalkerPortalDiscovery как при ручном добавлении, сохранение без перехода; ремонт уже созданных пустых M3U и непроверенных порталов (раз за запуск). Курсор двигается только если все операции применились.
- Команды: setActiveProfile, setShareSources, createProfile, deleteProfile (главный нельзя), moveSource, resetSync, log. Журнал `account.log` в папке данных приложения (без секретов и адресов).
- «Настройки → Аккаунт» в стиле неонового стекла: вход/регистрация/новый пароль сегментом, поля с иконками и показом пароля, вход по QR, код восстановления с «Копировать», после входа — статус синхронизации, «Синхронизировать», «Загрузить всё заново», карточки профилей (выбор, галочка «Видит плейлисты главного», удаление с подтверждением, создание), «Источники по профилям» (перенос), выход с подтверждением. ru/en/de.
- Stalker: HTML в названиях каналов/фильмов убирается (`cleanStalkerTitle`).
- Папка данных: `~/.iptvnator` копируется в `~/.yaiplayer` один раз при запуске (старая не трогается; при открытой базе копия откладывается; проверка числа файлов и размера; при сбое остаёмся на старой).
- Тесты: account/profiles.spec.ts (5: нет переноса профиля после входа, правка остаётся в профиле, новый источник в активный профиль и перенос, удаление профиля, полный pull для старых ссылок), path-utils.spec.ts (+4).

Известно, не исправлено:
- Часть Stalker-каналов во встроенном (браузерном) плеере обрывается ошибкой декодирования (`unknown-playback-error`, vhs/segment): Chromium не умеет часть аудио/видео в TS (MP2/AC3 и т.п.). Обход: MPV или VLC как внешний плеер. Также один MAC одновременно на ТВ и компьютере портал может выбивать.

## 0.2.4 — встроенный MPV (18.12.2026 03:00, чат Десктоп, Claude Опус)

- Решение владельца: всё играет во встроенном плеере. ExoPlayer на Windows/Mac невозможен (только Android). Схема: сначала быстрый web-плеер (Chromium), а поток, который он не может декодировать (MP2/AC3 в TS и т.п., ошибки unsupported-codec / media-decode-error / unknown-playback-error / unsupported-container / browser-access-error), сам продолжается во встроенном MPV в том же окне, один раз на видео. Сетевые ошибки и DRM — как раньше, панель диагностики.
- Код: `libs/ui/playback/.../web-player-embedded-mpv-fallback.ts` (+spec), хук `autoMoveToEmbeddedMpv` в `web-player-recovery-controller.ts`, используется существующий `WebPlayerEmbeddedMpvMove`.
- Настройка «Автопереход на встроенный MPV» (`embeddedMpvFallback`, по умолчанию вкл.), видна на ПК, когда выбран web-плеер и MPV доступен. «Встроенный MPV» основным — обычный выбор плеера в «Настройки → Воспроизведение».
- Сборка Windows (`.github/workflows/desktop.yml`): libmpv из закреплённой LGPL-сборки `tools/embedded-mpv/windows-runtime-pin.json` (zhongfly/mpv-winbuild, проверка SHA-256), кэш по SHA; IPTVNATOR_REQUIRE_EMBEDDED_MPV=1 на Windows; проверка `native/embedded_mpv.node` и `lib/mpv*.dll`. ВНИМАНИЕ: релиз-источник хранится ~30 дней (опубликован 2026-12-09) — после истечения сборка держится на кэше; обновлять пин через `node tools/embedded-mpv/update-windows-runtime-pin.mjs`.
- Mac: встроенный MPV пока НЕ собирается (нужна сборка libmpv из исходников, `build-macos-runtime.mjs`, у автора помечено как тестовое). На Mac автопереход просто не срабатывает, работает как раньше.
