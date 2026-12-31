// Playlists, guide and an Xtream/Stalker look-alike for tests.
import http from "node:http";
import fs from "node:fs";
const cors = { "Access-Control-Allow-Origin": "*" };
const M3U = '#EXTM3U url-tvg="http://127.0.0.1:4180/epg.xml"\n' + Array.from({ length: 3000 }, (_, i) => `#EXTINF:-1 tvg-id="ch${i + 1}" group-title="Группа ${i % 12 + 1}",Канал ${i + 1}\nhttp://127.0.0.1:4180/${i % 2 ? "live.ts" : "video.mp4"}`).join("\n");
const t = (d) => new Date(d).toISOString().replace(/[-:T]/g, "").slice(0, 14) + " +0000";
import zlib from "node:zlib";
const arcs = [];
let bigGz = null;
function big() {
  if (bigGz) return bigGz;
  if (fs.existsSync("/tmp/big.xml.gz")) return bigGz = fs.readFileSync("/tmp/big.xml.gz");
  const h = Math.floor(Date.now() / 36e5) * 36e5, z = (d) => new Date(d).toISOString().replace(/[-:T]/g, "").slice(0, 14) + " +0000";
  let x = "<tv>" + Array.from({ length: 2000 }, (_, i) => `<channel id="b${i}"><display-name>Большой ${i + 1}</display-name></channel>`).join("");
  for (let i = 0; i < 2000; i++) for (let n = -96; n < 192; n += 6) x += `<programme start="${z(h + n * 36e5)}" stop="${z(h + (n + 6) * 36e5)}" channel="b${i}"><title>Передача ${n} &amp; ко</title><desc>Описание</desc></programme>`;
  return bigGz = zlib.gzipSync(x + "</tv>");
}
let hits = 0, hangs = 0, arcHang = 0;
const once = new Set(); // one-time film links of the portal
const app = http.createServer((q, r) => {
  const u = new URL(q.url, "http://x");
  const send = (b, type = "application/json", code = 200) => { r.writeHead(code, { ...cors, "Content-Type": type }); r.end(typeof b === "string" || Buffer.isBuffer(b) ? b : JSON.stringify(b)); };
  if (u.pathname === "/list.m3u") return send(M3U, "audio/x-mpegurl");
  if (u.pathname === "/astra.m3u") return send('#EXTM3U\n#EXTINF:-1,Астра 1\nhttp://127.0.0.1:4180/play/a01\n#EXTINF:-1,Астра с обрывом\nhttp://127.0.0.1:4180/play/drop\n#EXTINF:-1,Фильм\nhttp://127.0.0.1:4180/film.mkv\n#EXTINF:-1,Астра AAC\nhttp://127.0.0.1:4180/play/aac\n#EXTINF:-1,Астра HLS\nhttp://127.0.0.1:4181/play/h1\n#EXTINF:-1,Рвётся\nhttp://127.0.0.1:4180/play/burst\n#EXTINF:-1,Замолкает\nhttp://127.0.0.1:4180/play/hang\n', "audio/x-mpegurl");
  if (q.headers.host.endsWith(":4181") && u.pathname === "/play/h1/index.m3u8") return send("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:200\n#EXT-X-MEDIA-SEQUENCE:1\n#EXTINF:60,\n/live.ts\n#EXT-X-ENDLIST\n", "application/vnd.apple.mpegurl");
  if (u.pathname.startsWith("/play/") && u.pathname.endsWith(".m3u8")) return send("no", "text/plain", 404);
  if (u.pathname === "/once.mp4") { if (!once.delete(u.searchParams.get("k"))) return send("expired", "text/plain", 403); return send(fs.readFileSync("/tmp/t.mp4"), "video/mp4"); }
  if (u.pathname === "/play/hits") return send(String(hits)); // how often the channel below was opened
  if (u.pathname === "/play/burst") { hits++; const b = fs.readFileSync("/tmp/t.ts"), n = 188 * 1500; return send(b.subarray(0, n), "video/MP2T"); } // a second or so, then the line is cut, always
  if (u.pathname.startsWith("/play/") && u.pathname !== "/play/hang") { // Astra: endless TS in real time, MP2 sound; "drop" cuts the line every 10 s
    const b = fs.readFileSync(u.pathname.endsWith("aac") ? "/tmp/t.ts" : "/tmp/astra.ts"), n = 188 * 260, t0 = Date.now(); let i = 0;
    r.writeHead(200, { "Content-Type": "video/MP2T" });
    const t = setInterval(() => { r.write(b.subarray(i, i + n)); i = (i + n) % (b.length - b.length % 188); if (u.pathname.endsWith("drop") && Date.now() - t0 > 10000) { clearInterval(t); r.destroy(); } }, 110);
    q.on("close", () => clearInterval(t)); r.on("error", () => clearInterval(t)); return;
  }
  if (u.pathname === "/film.mkv" || /^\/movie\/.*\.mkv$/.test(u.pathname)) {
    const f = "/tmp/film.mkv", s = fs.statSync(f).size, m = /bytes=(\d+)-(\d*)/.exec(q.headers.range || ""), a = m ? +m[1] : 0, b = m && m[2] ? +m[2] : s - 1;
    r.writeHead(m ? 206 : 200, { "Content-Length": b - a + 1, "Accept-Ranges": "bytes", ...(m ? { "Content-Range": `bytes ${a}-${b}/${s}` } : {}) });
    fs.createReadStream(f, { start: a, end: b }).pipe(r); return;
  }
  // a big playlist with a guide and a week of archive (the operator's kind)
  if (u.pathname === "/big.m3u") return send('#EXTM3U url-tvg="http://127.0.0.1:4180/big.xml.gz" catchup="flussonic" catchup-days="7"\n' + Array.from({ length: 2000 }, (_, i) => `#EXTINF:-1 tvg-id="b${i}" tvg-logo="http://127.0.0.1:4180/logo.png?${i}" group-title="Группа ${i % 20 + 1}",Большой ${i + 1}\nhttp://127.0.0.1:4180/fl/${i}/index.m3u8`).join("\n"), "audio/x-mpegurl");
  if (u.pathname === "/big.xml.gz") return send(big(), "application/gzip");
  if (u.pathname === "/logo.png") return send(Buffer.from("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==", "base64"), "image/png");
  if (u.pathname.startsWith("/fl/")) { arcs.push(u.pathname.split("/").pop()); return send("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:200\n#EXTINF:40,\n/live.ts\n#EXT-X-ENDLIST\n", "application/vnd.apple.mpegurl"); }
  // a source that falls silent with the line still open
  if (u.pathname === "/hang-reset") { hangs = 0; return send("ok"); }
  if (u.pathname === "/arc-hang") { arcHang = 1; return send("ok"); }
  if (u.pathname === "/play/hang") {
    hangs++; console.log("hang opened", hangs, q.headers["user-agent"]?.slice(0, 30), q.headers.range || ""); const b = fs.readFileSync("/tmp/t.ts"), quiet = hangs <= 2, step = 188 * Math.ceil(b.length / 188 / 80); let at = 0; // t.ts is 40 s: half a second a step
    r.writeHead(200, { "Content-Type": "video/mp2t", "Access-Control-Allow-Origin": "*" });
    const go = () => { if ((quiet && at > step * 16) || at >= b.length) return; r.write(b.subarray(at, at += step)); }; go(); go(); go();
    const t = setInterval(go, 500); r.on("close", () => clearInterval(t)); return;
  }
  if (u.pathname.startsWith("/timeshift/") && arcHang > 0) { arcs.push(u.pathname); arcHang = 0; const b = fs.readFileSync("/tmp/t.ts"); r.writeHead(200, { "Content-Type": "video/mp2t" }); r.write(b.subarray(0, 188 * Math.floor(b.length / 188 / 4))); return; }
  if (u.pathname.startsWith("/timeshift/")) { arcs.push(u.pathname); return send(fs.readFileSync("/tmp/t.ts"), "video/mp2t"); }
  if (u.pathname === "/arcs") return send(arcs);
  if (u.pathname === "/arc.mpg") { if (!once.delete(u.searchParams.get("k"))) return send("expired", "text/plain", 403); return send(fs.readFileSync("/tmp/t.ts"), "video/mpeg"); }
  if (u.pathname === "/page") return send("<!doctype html><html>hi</html>", "text/html");
  if (u.pathname === "/epg.xml") { const n = Date.now(); return send(`<?xml version="1.0"?><tv><channel id="ch1"><display-name>Канал 1</display-name></channel><programme start="${t(n - 1.8e6)}" stop="${t(n + 1.8e6)}" channel="ch1"><title>Передача сейчас</title><desc>О чём</desc></programme><programme start="${t(n + 1.8e6)}" stop="${t(n + 5.4e6)}" channel="ch1"><title>Передача потом</title></programme></tv>`, "text/xml"); }
  if (u.pathname === "/player_api.php") {
    if (u.searchParams.get("password") !== "p") return send({ user_info: { auth: 0 } });
    const a = u.searchParams.get("action");
    if (!a) return send({ user_info: { auth: 1 }, server_info: { time_now: new Date(Math.floor(Date.now() / 1000) * 1000 + 72e5).toISOString().replace("T", " ").slice(0, 19), timestamp_now: Math.floor(Date.now() / 1000) } }); // the panel lives two hours ahead of UTC
    if (a === "get_simple_data_table") { const h = Math.floor(Date.now() / 36e5) * 3600; return send({ epg_listings: Array.from({ length: 48 }, (_, i) => ({ title: Buffer.from("Икс " + (i - 40)).toString("base64"), description: "", start_timestamp: h + (i - 40) * 3600, stop_timestamp: h + (i - 39) * 3600 })) }); }
    if (a.endsWith("categories")) return send([{ category_id: "1", category_name: "Первая" }]);
    if (a === "get_live_streams") return send([{ num: 1, name: "Икс 1", stream_id: 11, category_id: "1", tv_archive: 1, tv_archive_duration: "5" }]);
    if (a === "get_vod_streams") return send([{ name: "Кино 1", stream_id: 21, category_id: "1", container_extension: "mp4", rating: "7.5" }, { name: "Кино MKV", stream_id: 22, category_id: "1", container_extension: "mkv" }]);
    if (a === "get_series") return send([{ name: "Сериал 1", series_id: 31, category_id: "1" }]);
    if (a === "get_series_info") return send({ info: {}, episodes: { 1: [{ id: "41", episode_num: 1, title: "Пилот", season: 1 }] } });
    return send({ epg_listings: [] });
  }
  if (u.pathname.endsWith("portal.php")) {
    const a = u.searchParams.get("action");
    if (a !== "handshake" && q.headers.authorization !== "Bearer TK") return send("Authorization failed.", "text/plain");
    if (a === "handshake") return send({ js: { token: "TK" } });
    if (a === "get_profile") return send({ js: { id: "1" } });
    if (a === "get_genres") return send({ js: [{ id: "*", title: "All" }, { id: "5", title: "Новости" }] });
    if (a === "get_all_channels") return send({ js: { data: [{ id: "7", name: "Портал 7", number: "1", tv_genre_id: "5", cmd: "ffmpeg http://localhost/ch/7_", enable_tv_archive: 1, tv_archive_duration: 72 }] } });
    // as the operator's portal: no series section, shows lie among the films, one record for all seasons
    if (a === "get_categories" && u.searchParams.get("type") === "series") return send({ js: false });
    if (a === "get_categories") return send({ js: [{ id: "*", title: "All" }, { id: "3", title: "Кино" }, { id: "4", title: "Сериалы" }] });
    if (a === "get_ordered_list" && (u.searchParams.get("category") === "4" || u.searchParams.get("search") === "Король гольфа")) return send({ js: { data: [{ id: "77", name: "Король гольфа [09 из 10] [ua] [ru]", category_id: "4", has_seasons: 1, series: [1001001, 1001002, 1002001], year: "2026", cmd: "http://127.0.0.1:4180/show.mpg" }], total_items: 1, max_page_items: 14 } });
    if (a === "create_link" && u.searchParams.get("cmd") === "/media/77.mpg") return send({ js: { cmd: u.searchParams.get("series") === "1002001" ? "ffmpeg http://127.0.0.1:4180/video.mp4" : "ffmpeg http://127.0.0.1:4180/video.mp4?e=1" } });
    if (a === "get_ordered_list") return send({ js: { data: [{ id: "55", name: "Фильм с портала", category_id: "3", cmd: "http://127.0.0.1:4180/once.mp4" }], total_items: 1, max_page_items: 14 } });
    if (a === "create_link" && u.searchParams.get("type") === "vod") { const k = String(Math.random()); once.add(k); return send({ js: { cmd: "?k=" + k } }); }
    if (a === "create_link" && u.searchParams.get("type") === "tv_archive") {
      const m = /^auto \/media\/(e\d+)\.mpg$/.exec(u.searchParams.get("cmd")); arcs.push(u.searchParams.get("cmd"));
      if (!m) return send({ js: null });
      const k = String(Math.random()); once.add(k); return send({ js: { cmd: "ffmpeg http://127.0.0.1:4180/arc.mpg?k=" + k } });
    }
    if (a === "get_short_epg") { const h = Math.floor(Date.now() / 36e5) * 3600; return send({ js: [{ name: "Сейчас на портале", start_timestamp: h, stop_timestamp: h + 3600 }] }); }
    if (a === "get_simple_data_table") { // whole days, ten rows a page, as Ministra does
      const d0 = new Date(u.searchParams.get("date") + "T00:00:00").getTime() / 1000, pg = +u.searchParams.get("p");
      const all = Array.from({ length: 24 }, (_, i) => ({ id: "e" + (d0 + i * 3600), name: "Час " + i, descr: "", start_timestamp: String(d0 + i * 3600), stop_timestamp: String(d0 + i * 3600 + 3600), mark_archive: 1 }));
      return send({ js: { total_items: 24, max_page_items: 10, data: all.slice(pg * 10 - 10, pg * 10) } });
    }
    if (a === "create_link") return send({ js: { cmd: "ffmpeg http://127.0.0.1:4180/video.mp4" } });
    return send({ js: [] });
  }
  if ((u.pathname === "/video.mp4" || u.pathname.startsWith("/movie/")) && fs.existsSync("/tmp/t.mp4")) return send(fs.readFileSync("/tmp/t.mp4"), "video/mp4");
  if ((u.pathname === "/live.ts" || u.pathname.startsWith("/live/")) && fs.existsSync("/tmp/t.ts")) return send(fs.readFileSync("/tmp/t.ts"), "video/mp2t");
  send("no", "text/plain", 404);
}).listen(4180, "127.0.0.1");
http.createServer((q, r) => app.emit("request", q, r)).listen(4181, "127.0.0.1");
