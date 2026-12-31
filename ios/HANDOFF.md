# YAiPlayer iOS: передача работы

Ветка `test/ios`, папка `ios/`. Реестр — `HANDOFF.md` в корне, п.474–476. Что сделано по функциям — `PARITY.md`.

## Правила
- Код пишет только Claude. Код Android (GPL) сюда не копировать, повторять поведение и вид.
- Радио не добавлять. Репозитории Slyx, сервер, сайт, Android и релиз не менять.
- `clients/**` и `docs/BETA_NOTES.md` в этой ветке не трогать: от них выходит Android-бета.
- Репозиторий открытый: без паролей, ключей, плейлистов и адресов порталов.
- Сборку в чате не ждать: поставить напоминание и проверить самому.

## Устройство
- `model … shared` — наше ядро (Kotlin Multiplatform) из Slyx-iOS, ветка `claude/ios-2.0`. Swift видит его через `CoreBridge`.
- `App` — SwiftUI, iOS 16+. `AppStore` — состояние, `CatalogStore` — SQLite, `Account*` — аккаунт и шифрование, `YaiRoutes` — сервер и ретрансляторы.
- `PhoneShell` / `PadShell` — Классика, `VizoShell` — VIZO, `MateShell` — Mate (только iPad в горизонтали).
- Плеер: AVPlayer, при неудаче MobileVLCKit.
- Разделы выключает флаг сервера `iosOff` из `GET /v1/config`: список из `live, movies, series, sport, guide, multi, local, remote`.

## Сборка
- `.github/workflows/ios.yml`: тесты ядра, сборка, тесты в симуляторах, IPA.
- Итоги и снимки — ветка `ci-shots-ios` (`status.txt`, `build-errors.txt`, журналы наборов). IPA и проект Xcode — ветка `ios-build`.
- Пока идёт задание `build`, новый push его отменяет: сначала дождаться сохранения кэша.

## Журнал
- 31.12 (Claude, Opus 5.6): ядро, приложение, аккаунт, темы, спорт, порядок каналов, выключение разделов. Тесты ядра на JVM прошли. Сборка iOS ещё не подтверждена, снимки с эталонами не сравнивались.
