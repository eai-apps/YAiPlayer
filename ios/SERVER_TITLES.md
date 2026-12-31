# Предложение для сервера: описания фильмов без своего ключа

**Состояние: сервер НЕ изменён, ждёт решения владельца.** Приложение iOS этот адрес уже умеет спрашивать; пока сервер отвечает 404, оно повторяет вопрос не чаще раза в сутки.

## Что получится
`GET /v1/titles?kind=movie|tv&title=…&year=…&language=ru` → `{"title": {name, year, overview, rating, genres, cast, director, backdrop, poster, trailer}}` или `{"title": null}`, если не нашлось. Вход в аккаунт не нужен, гостям тоже работает.

## Что решить владельцу
- Ключ: бесплатная учётная запись на themoviedb.org. Условия TMDB: указать их как источник; для платного приложения нужен отдельный договор.
- Приватность: сервер видит название фильма и адрес спросившего. Название не пишется в журнал и не связывается с аккаунтом, адрес живёт только в памяти для ограничения (120 вопросов за 10 минут).

## Правка
1. Новый файл `worker/src/titles.js`:

```js
// Film and series details for apps without their own TMDB key. The key lives only in the TMDB_KEY secret.
// Titles are neither logged nor tied to an account; ready answers are kept for 30 days without the asker.
const LANG = /^[a-z]{2}(-[A-Z]{2})?$/;
const DAY = 86_400_000;

export function registerTitles(app, { db, env, fetchFn, fail }) {
  let recent = new Map(); // address -> request times; memory only
  const limit = (ip) => {
    const now = Date.now();
    if (recent.size > 5000) recent = new Map();
    const list = (recent.get(ip) ?? []).filter((t) => now - t < 600_000);
    if (list.length >= 120) fail(429, 'too_many_attempts', 'try again later');
    recent.set(ip, [...list, now]);
  };
  const ask = async (path, query) => {
    const url = new URL(`https://api.themoviedb.org/3${path}`);
    for (const [k, v] of Object.entries({ ...query, api_key: env.TMDB_KEY })) if (v) url.searchParams.set(k, v);
    const res = await fetchFn(url.href, { signal: AbortSignal.timeout(8000) });
    if (!res.ok) fail(502, 'fetch_failed', `tmdb answered ${res.status}`);
    return res.json();
  };
  const names = (list, n) => (list ?? []).map((x) => x.name).filter(Boolean).slice(0, n);

  app.get('/v1/titles', async (c) => {
    if (!env.TMDB_KEY) fail(404, 'not_found', 'titles are off');
    const kind = c.req.query('kind') === 'tv' ? 'tv' : 'movie';
    const title = (c.req.query('title') ?? '').trim();
    const year = /^(19|20)\d\d$/.test(c.req.query('year') ?? '') ? c.req.query('year') : '';
    const language = LANG.test(c.req.query('language') ?? '') ? c.req.query('language') : 'en';
    if (!title || title.length > 200) fail(400, 'bad_request', 'title invalid');
    const id = [kind, language, year, title.toLowerCase()].join('|');
    const now = Date.now();
    const saved = await db.get('SELECT body, at FROM titles WHERE id = ?', [id]);
    if (saved && now - saved.at < 30 * DAY) return c.json({ title: JSON.parse(saved.body) });
    limit(c.req.header('CF-Connecting-IP') ?? 'unknown');

    const by = kind === 'tv' ? 'first_air_date_year' : 'year';
    let hits = (await ask(`/search/${kind}`, { query: title, language, [by]: year })).results ?? [];
    if (!hits.length && year) hits = (await ask(`/search/${kind}`, { query: title, language })).results ?? [];
    let out = null;
    if (hits.length) {
      const f = await ask(`/${kind}/${hits[0].id}`, { language, append_to_response: 'credits,videos', include_video_language: `${language},en` });
      out = {
        name: f.name ?? f.title ?? title,
        year: (f.first_air_date ?? f.release_date ?? '').slice(0, 4),
        overview: f.overview ?? '',
        rating: f.vote_average ?? 0,
        genres: names(f.genres, 3),
        cast: names(f.credits?.cast, 8),
        director: (kind === 'tv' ? names(f.created_by, 1)[0] : f.credits?.crew?.find((x) => x.job === 'Director')?.name) ?? '',
        backdrop: f.backdrop_path ?? '',
        poster: f.poster_path ?? '',
        trailer: f.videos?.results?.find((x) => x.site === 'YouTube' && x.type === 'Trailer')?.key ?? '',
      };
    }
    await db.run('INSERT INTO titles (id, body, at) VALUES (?, ?, ?) ON CONFLICT(id) DO UPDATE SET body = excluded.body, at = excluded.at', [id, JSON.stringify(out), now]);
    return c.json({ title: out });
  });
}
```

2. В `worker/src/app.js`: `import { registerTitles } from './titles.js';` и вызов `registerTitles(app, { db, env, fetchFn, fail });` рядом с остальными адресами.
3. Таблица в `worker/src/schema.js`: `CREATE TABLE IF NOT EXISTS titles (id TEXT PRIMARY KEY, body TEXT NOT NULL, at INTEGER NOT NULL);`
4. Секрет `TMDB_KEY` у Worker `yaiplayer-api` (вводит владелец). Нет секрета — адрес отвечает 404, всё остальное работает как раньше.
5. Перед выкладкой: копия базы D1, затем проверка на бете.

Модуль проверен отдельно на подставных ответах: без ключа 404, повторный вопрос берётся из базы, лимит срабатывает. С настоящим TMDB и в самом сервере не запускался.
