# Контракт клиента Stalker и прокси потоков

Воркер пишет координатор. Клиент в `msx/web` вызывает только эти пути относительно `VITE_API_URL`.

## POST `/stalker/handshake`

Тело: `{ "url": "<портал>", "mac": "00:1A:79:..." }`  
Заголовок: `Authorization: Bearer <токен аккаунта>` если есть.  
Ответ: `{ "token": "<сессия портала>" }`

## GET `/stalker/channels`

Заголовок `X-Stalker-Token`. Ответ: `{ "channels": [ { "id", "name", "cmd", "logo", "tv_genre_id" } ] }`

## GET `/stalker/vod`

Ответ: `{ "items": [ { "id", "name", "year", "rating", "description", "cmd" } ] }`

## POST `/stalker/link`

Тело: `{ "cmd": "<команда портала>" }`  
Ответ: `{ "url": "<прямая ссылка на поток>" }`

## GET `/stalker/epg?channel=<id>`

Ответ: `{ "programmes": [ { "start", "stop", "title", "desc" } ] }`

## GET `/proxy/stream?url=<urlencoded>&token=<токен>`

Прокси HTTP-потока на HTTPS-страницу. Ответ — байты потока, CORS `*`.  
Клиент включает прокси, если страница открыта по HTTPS, а поток по HTTP, и показывает метку «Прокси включён».

Мок для тестов: `msx/web/tests/mock-stalker.ts` и `tests/mock-server.mjs`.
