# MSX HANDOFF (проект «YAiPlayer на MSX»)
Ветка: test/msx, папка msx/. Работаем только с аккаунтом eai-apps.

## Доступы (проверено 2026-12-21)
- GitHub eai-apps: eai-apps/YAiPlayer чтение и запись в test/msx — есть
- Cloudflare / деплой / секреты: не трогались (делает координатор)
- Клон: папка уже была, выполнено переключение на test/msx

## Реестр
- [x] 20.12 решение пользователя: реализовать как Лампа (link: на наш веб-клиент)
- [x] FEASIBILITY.md первая версия
- [x] Задание B: каркас веб-клиента Vite+TS в msx/web
- [x] start.json / menu.json / иконка / CORS _headers
- [x] Роутер, i18n ru/en/de, фокус D-pad, карта клавиш, Back
- [x] Диагностика /tv/#/diag
- [x] Вход, гость, профили, PIN, локальное хранение токена
- [x] Источники M3U/Xtream/Stalker-клиент, мок, QR/PIN страница /pair
- [x] Live, EPG, VOD, series, favorites, search, settings, player
- [x] Unit-тесты 16/16, e2e 5/5 клавиатурой, check:es5, workflow msx-web.yml
- [x] Скриншоты экранов 1920 и 1280 в msx/web/docs/screens (заглушки, без логотипов каналов)
- [ ] Проверка на реальных Samsung/LG/Fire/Android TV
- [ ] Живой воркер Stalker/прокси (контракт в STALKER_CONTRACT.md)
- [ ] Полный ECDH pair как на Android (WebCrypto P-256 на старых ТВ)
- [ ] Почтовый ящик PIN между телефоном и ТВ на воркере (сейчас localStorage и мок)

## Решения
- Свой веб-клиент, MSX только дверь через link:
- Код clients/web и android не копировался
- Публичные тексты без запрещённых формулировок
- Pair с телефона: компаньон msx/web/public/pair (на сайте /pair открывается лендинг)
- Домен в JSON через __MSX_HOST__ / __WEB_HOST__
- start.json parameter: content:https://__MSX_HOST__/msx/start.json
- Бандл index-legacy gzip около 135 КБ

## Риски
- Старые Tizen/webOS: ES5, MSE, TS, mixed content
- QR pair между телефоном и ТВ без общего сервера работает только в одном браузере; для боя нужен endpoint воркера
- Account sync на реальном API зависит от CORS Worker
- На реальном ТВ hls.js/mpegts.js не проверены
- Список 10 000 каналов открывается виртуализацией (~12 видимых строк), на слабом ТВ ещё не мерили память

## Проверка координатора 22.12
- [x] typecheck, lint, 16/16, check:es5, e2e 5/5 (локально, установленный Chromium)
- [x] исправлена раскладка сборки: приложение в dist/tv, /msx и /pair в корне (иначе /tv была пустой)
- [x] демо-данные и профиль «Семья» только при ?mock=1 / ?e2e=1
- [x] синхронизация временно только на чтение: отправка не совпадала с Android и могла испортить аккаунт
- [ ] переписать отправку по AccountService.kt / AccountFavorites.kt (профили из /v1/profiles, rev, удаления, избранное)
- [ ] читать избранное в формате data.items[] (сейчас не читается)
- [ ] вход по аккаунту не работает с домена MSX: CORS у yaiplayer-api разрешает только yaiplayer.pages.dev (менять воркер после бэкапа и согласия владельца)

## Выкладка 22.12 (версия 0.1.1)
- [x] Cloudflare Pages `yai-msx` (GitHub eai-apps/YAiPlayer, ветка test/msx, root msx/web, сборка сама при push в msx/*); переменные MSX_HOST, WEB_HOST = yai-msx.pages.dev
- [x] исправлен «Start Error»: start.json ссылается на menu.json; убран двойной заголовок CORS в _headers
- [x] проверено в веб-версии MSX: меню → плитка YAiPlayer → Continue → экран входа
- [ ] проверить на телевизоре: Settings → Start Parameter → Setup → `yai-msx.pages.dev`
- [ ] экран входа: поля «Логин/Пароль» выглядят задвоенными, вид не как в Android-плеере
- [ ] плитка «Сбросить кэш» (action cleaning) не проверена
- [ ] поправить docs/DEPLOY.md под фактическую выкладку
