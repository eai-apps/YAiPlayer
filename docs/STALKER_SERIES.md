# Сериалы Stalker-портала оператора (структура на 30.12.2026)

Для чатов Windows/Mac, Navi, MSX и miptv. Проверено на сервере (только чтение).

- Раздела сериалов нет (`type=series&action=get_categories` отвечает `false`): сериалы лежат в фильмах (`type=vod`).
- Многосезонный сериал — одна запись: `series` = [1001001, …, 1002009], `has_seasons`=1.
  Код серии = 1000000 + сезон × 1000 + серия. Односезонный — `series` = [1, 2, 3…].
- Сериал определять по непустому `series` (или `has_seasons`/`is_series`): пометки [S01] в названии больше нет.
- `cmd` записи — адрес файла одной серии. Ссылку получать так:
  `type=vod&action=create_link&cmd=/media/<id записи>.mpg&series=<код серии>`.
  На `cmd=<адрес файла>` портал отвечает `nothing_to_play`.
- `movie_id=` портал игнорирует (отдаёт весь каталог).

Образец: приложение — `StalkerClient.kt` (`splitEpisodeCode`, `mediaEpisodeRef`), `StreamUrlResolver.resolveMediaEpisode`;
веб-плеер — `yai-cloud/player/js/stalker.js`.
