# План задачи 2: вход в аккаунт YAiPlayer и синхронизация (десктоп)

Составил Claude (Опус), 17.12.2026, чат «Десктоп». Оценки не проверены сборкой.

## Что есть у нас (сервер yai-cloud, контракт docs/SYNC_API.md)
- Адрес: https://yaiplayer-api.yai-media-player.workers.dev, плюс три ретранслятора с закреплёнными сертификатами
  (clients/owntv-core/.../account/ApiRoutes.kt) — для пользователей, у которых Cloudflare заблокирован.
- Вход: POST /v1/auth/register, /v1/auth/login {login, password, device:{name, kind}}, /v1/auth/logout,
  /v1/auth/recover. Сервер принимает kind только tv / phone / web.
- Вход по коду и QR: /v1/pair/start → код на экране → телефон подтверждает /v1/pair/confirm → /v1/pair/poll
  отдаёт токен и ключ данных, завёрнутый под временный ключ устройства (ECDH P-256 + HKDF «yai-key-transfer-v1»).
- Шифрование секретов на устройстве: ключ данных AES-256-GCM, обёртка паролем PBKDF2-SHA256 310 000,
  код восстановления. Эталон: clients/owntv-core/.../account/AccountCrypto.kt и сайт yai-cloud site/src/keys.js.
- Записи /v1/sync (cursor, rev, baseRev, «новее побеждает»): source, favorite, hidden_category, setting, progress.
- Профили: GET/POST/PATCH/DELETE /v1/profiles.

## Что есть у IPTVnator
- Его синхронизация — это свой сервер (настольный или на NAS, «Connectivity», Cloudflare Tunnel), а не аккаунт.
  Модели: источники с instanceId/incarnation, избранное по FavoriteReference (m3u — хеш адреса, xtream/stalker — id),
  история и активность через outbox/receipts в SQLite.
- Вывод: их протокол на наш НЕ натягиваем. Пишем свой модуль «Аккаунт YAiPlayer» в electron-backend,
  который читает и пишет их локальные таблицы (источники, избранное, профили) через существующие сервисы.

## Сопоставление данных
| Наше | У них | Риск |
|---|---|---|
| source {type m3u/xtream/stalker, name, url, epgUrl} + secret {url (m3u), username, password, mac, serial, deviceId, deviceId2, signature} | плейлист / Xtream / Stalker-портал | низкий: поля есть у обоих |
| favorite: одна запись на профиль+источник, items [{t: LIVE/MOVIE/SERIES, rid, name, at}, {t: EPISODE, srid, sname, rid, season, ep, at}] | FavoriteReference по provider id | средний: для M3U у них хеш адреса, у нас rid/имя — сопоставлять по tvg-id, потом по имени |
| профиль {id, name, isMain, pinHash} | профили IPTVnator | средний: главный профиль = их «Default» |
| progress, setting, hidden_category | история/позиции, настройки | Android их пока не синхронизирует (корневой HANDOFF, открытый пункт 7) — делать вторым этапом |

## Этапы
1. Этап 1 (Cursor): экран «Аккаунт» (вход по логину/паролю, регистрация, вход по коду/QR с телефона, выход),
   шифрование как в Android (тесты на совпадение с keys.js), обмен источниками и избранным в обе стороны,
   профили, ретрансляторы. Своя самохостинг-синхронизация IPTVnator (Connectivity, туннель) скрывается
   из интерфейса, код остаётся. Оценка: 1–1,5 недели работы помощника.
2. Этап 2: история и позиции просмотра, настройки, скрытые категории — вместе с Android (паритет).
3. Сервер: на этапе 1 не меняем (kind = web, имя устройства «YAiPlayer Desktop (Windows/Mac)»).
   Если позже нужен отдельный kind desktop — только с бэкапом и по слову владельца.

## Как проверять без риска для боевого сервера
- Интеграционные тесты — против локального сервера yai-cloud (worker, режим node), не против боевого.
- На боевом сервере проверяет только владелец своим тестовым аккаунтом.
