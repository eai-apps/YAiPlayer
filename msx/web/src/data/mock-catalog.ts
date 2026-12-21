import { M3uChannel } from "./m3u";
import { XmltvProgramme } from "./xmltv";

export function mockChannels(): M3uChannel[] {
  var groups = ["Новости", "Кино", "Спорт", "Детские", "Музыка"];
  var out: M3uChannel[] = [];
  for (var i = 1; i <= 48; i++) {
    var g = groups[(i - 1) % groups.length];
    out.push({
      name: "Канал " + i,
      url: "https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8",
      group: g,
      tvgId: "ch" + i,
      tvgName: "Канал " + i,
      tvgLogo: "",
      tvgChno: String(i),
      catchup: i % 7 === 0 ? "1" : "",
      extras: {}
    });
  }
  return out;
}

export function mockEpg(now?: number): XmltvProgramme[] {
  var t0 = now || Date.now();
  var startHour = t0 - (t0 % 3600000) - 3600000;
  var out: XmltvProgramme[] = [];
  for (var c = 1; c <= 48; c++) {
    for (var s = 0; s < 12; s++) {
      var st = startHour + s * 3600000;
      out.push({
        channel: "ch" + c,
        start: st,
        stop: st + 3600000,
        title: "Передача " + (s + 1),
        desc: "Описание передачи"
      });
    }
  }
  return out;
}

export function mockMovies(): any[] {
  var out: any[] = [];
  for (var i = 1; i <= 18; i++) {
    out.push({
      id: "m" + i,
      name: "Фильм " + i,
      year: 2000 + (i % 24),
      rating: (6 + (i % 4)) + ".1",
      plot: "Описание фильма " + i,
      url: "https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/BigBuckBunny.mp4"
    });
  }
  return out;
}

export function mockSeries(): any[] {
  return [
    {
      id: "s1",
      name: "Сериал 1",
      seasons: [
        { season: 1, episodes: [{ id: "s1e1", name: "Серия 1", url: "https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/BigBuckBunny.mp4" }, { id: "s1e2", name: "Серия 2", url: "https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/ElephantsDream.mp4" }] },
        { season: 2, episodes: [{ id: "s2e1", name: "Серия 1", url: "https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/BigBuckBunny.mp4" }] }
      ]
    }
  ];
}

export function bigPlaylist(n: number): M3uChannel[] {
  var out: M3uChannel[] = [];
  for (var i = 1; i <= n; i++) {
    out.push({
      name: "Канал " + i,
      url: "http://example.invalid/live/" + i + ".ts",
      group: "Группа " + (i % 40),
      tvgId: "id" + i,
      tvgName: "Канал " + i,
      tvgLogo: "",
      tvgChno: String(i),
      catchup: "",
      extras: {}
    });
  }
  return out;
}
