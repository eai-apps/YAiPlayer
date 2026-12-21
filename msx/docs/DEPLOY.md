# Сборка и выкладка веб-клиента YAiPlayer для Smart TV

Координатор выкладывает статику. Этот документ только описывает, что собрать и какие адреса отдать.

## Сборка

```
cd msx/web
npm ci
set MSX_HOST=tv.example
set WEB_HOST=tv.example
npm run release:bump
npm run build
npm run check:es5
```

`scripts/build-info.mjs` подставляет `__MSX_HOST__` и `__WEB_HOST__`, пишет `build.json` с версией `0.1.N`.

Результат: `msx/web/dist/` (`index.html`, hashed assets, `_headers`, `pair/`, `msx/start.json`, `msx/menu.json`).

На хосте:
- `https://<домен>/tv/` — веб-клиент
- `https://<домен>/tv/#/diag` — диагностика
- `https://<домен>/pair/` — страница телефона для ввода плейлиста (на сайте `/pair` сейчас открывает лендинг, поэтому компаньон лежит в билде)
- `https://<домен>/msx/start.json` — Start Object
- `https://<домен>/msx/menu.json` — меню-дверь

JSON нужно отдавать с `Access-Control-Allow-Origin: *` (файл `_headers`).

## Как включить на телевизоре

1. Установить приложение Media Station X.
2. Settings → Start Parameter → Setup.
3. Ввести адрес `https://<домен>/msx/start.json` либо короткий алиас.
4. Для короткого ввода зарегистрировать полный URL на is.gd или v.gd и ввести `id:igd:<алиас>` или `id:vgd:<алиас>` (только строчные буквы и цифры).
5. После загрузки выбрать крупный пункт YAiPlayer — откроется `/tv/`.

Пункт «Диагностика» открывает `/tv/#/diag`. Пункт сброса кэша выполняет действие `cleaning`.

## Переменные

- `VITE_API_URL` — адрес Worker API, по умолчанию `https://yaiplayer-api.yai-media-player.workers.dev`
- `VITE_SITE_URL` — сайт, по умолчанию `https://yaiplayer.pages.dev`
- `MSX_HOST` / `WEB_HOST` — хост без протокола для подстановки в JSON

Воркер Stalker и прокси потоков пишет координатор. Клиент ходит на `/stalker/*` и `/proxy/stream` по `msx/docs/STALKER_CONTRACT.md`.

Для добавления источника с телефона на другой устройство нужен почтовый ящик по PIN (сейчас компаньон пишет в `localStorage` того же браузера и в мок ` /pair/mailbox`). Координатору: либо выложить `dist/pair/`, либо добавить на Worker `POST/GET` ящик по 6-значному PIN.
