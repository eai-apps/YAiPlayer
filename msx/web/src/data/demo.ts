// Only for tests and screenshots (?mock=1).
import { Catalog, VodList } from "./catalog";
var G = ["Общие", "Кино", "Спорт", "Детские", "Музыка", "Познавательные"];
export function demoCatalog(): Catalog {
  var ch = [];
  for (var i = 1; i <= 600; i++) ch.push({ id: "c" + i, name: "Канал " + i + (i % 4 ? "" : " HD"), num: String(i), group: "g" + (i % 6), url: "https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8", arch: i % 3 ? 0 : 3 });
  return { channels: ch, groups: G.map(function (n, i) { return { id: "g" + i, name: n }; }), epgUrl: "", at: Date.now() };
}
export function demoVod(series: boolean): VodList {
  var it = [];
  for (var i = 1; i <= 120; i++) it.push({ id: (series ? "s" : "m") + i, name: (series ? "Сериал " : "Фильм ") + i, group: "v" + (i % 4), year: String(2000 + i % 26), rating: (6 + (i % 30) / 10).toFixed(1), plot: "Короткое описание: завязка, герои и настроение. Текст нужен, чтобы проверить, как карточка держит несколько строк.", genre: "Драма, приключения", url: "/tv/none.mp4", series: series });
  return { groups: ["Новинки", "Драма", "Комедия", "Приключения"].map(function (n, i) { return { id: "v" + i, name: n }; }), items: it };
}
