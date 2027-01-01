#!/usr/bin/env python3
"""A pretend operator for the CI walk-through of MIP Player: the panel (/api/app/*), a playlist with a guide and archive,
and a Stalker portal shaped like the real one (docs/STALKER_SERIES.md). Nothing here is real data."""
import json, re, sys, time, os
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlparse, parse_qs
PORT = 8099
HOST = f"http://10.0.2.2:{PORT}"
VIDEO = sys.argv[1]
GROUPS = ["Новости", "Кино", "Спорт", "Музыка", "Развлекательные"]
CH = [(i, f"Тест {GROUPS[i % 5]} {i + 1}", GROUPS[i % 5]) for i in range(30)]
FILMS = [(500 + i, f"Проверочный фильм {i + 1}") for i in range(24)]
SHOWS = [(700, "Король проверки [01 из 19] [ua] [ru]", [1001000 + n for n in range(1, 6)] + [1002000 + n for n in range(1, 5)]), (701, "Короткий сериал", [1, 2, 3])]

def m3u():
    out = [f'#EXTM3U url-tvg="{HOST}/epg.xml"']
    for i, name, group in CH:
        out += [f'#EXTINF:-1 tvg-id="ch{i}" tvg-rec="3" catchup="append" catchup-days="3" catchup-source="?utc=${{start}}" group-title="{group}",{name}', f"{HOST}/live/{i}.ts"]
    return "\n".join(out)

def slots():
    start = int(time.time()) // 1800 * 1800 - 48 * 1800
    return [(start + k * 1800, start + (k + 1) * 1800, f"Передача {k + 1}") for k in range(144)]

def xmltv():
    fmt = lambda t: time.strftime("%Y%m%d%H%M%S +0000", time.gmtime(t))
    out = ['<?xml version="1.0" encoding="UTF-8"?><tv>'] + [f'<channel id="ch{i}"><display-name>{n}</display-name></channel>' for i, n, _ in CH]
    out += [f'<programme channel="ch{i}" start="{fmt(a)}" stop="{fmt(b)}"><title>{t}</title><desc>Описание передачи для проверки.</desc></programme>' for i, _, _ in CH for a, b, t in slots()]
    return "".join(out) + "</tv>"

def page(items, p, per=14):
    p = max(int(p or 1), 1)
    return {"total_items": len(items), "max_page_items": per, "selected_item": 0, "cur_page": p, "data": items[(p - 1) * per:p * per]}

def portal(q):
    t, a = q.get("type"), q.get("action")
    if a == "handshake": return {"token": "TESTTOKEN", "random": "x"}
    if a == "get_profile": return {"id": 1, "status": 0, "name": "test", "mac": "00:1A:79:00:00:01"}
    if a == "get_main_info": return {"mac": "00:1A:79:00:00:01", "phone": "2030-01-01"}
    if t == "itv":
        rows = [{"id": str(900 + i), "name": n.replace("Тест", "Портал"), "number": str(i + 1), "cmd": f"ffmpeg {HOST}/live/{i}.ts", "tv_genre_id": str(i % 5 + 1), "logo": "", "xmltv_id": "", "tv_archive_duration": "72", "enable_tv_archive": 1} for i, n, _ in CH]
        if a == "get_genres": return [{"id": "*", "title": "All"}] + [{"id": str(k + 1), "title": g} for k, g in enumerate(GROUPS)]
        if a == "get_all_channels": return {"total_items": len(rows), "max_page_items": len(rows), "data": rows}
        if a == "get_ordered_list": return page([r for r in rows if q.get("genre") in ("*", r["tv_genre_id"])], q.get("p"))
        if a == "create_link": return {"id": 1, "cmd": q.get("cmd", "")}
        line = lambda i: [{"id": f"{i}{k}", "ch_id": str(900 + i), "start_timestamp": s, "stop_timestamp": e, "name": n, "descr": "", "time": time.strftime("%Y-%m-%d %H:%M:%S", time.gmtime(s)), "time_to": time.strftime("%Y-%m-%d %H:%M:%S", time.gmtime(e))} for k, (s, e, n) in enumerate(slots()[40:100])]
        if a == "get_epg_info": return {"data": {str(900 + i): line(i) for i, _, _ in CH}}
        if a == "get_short_epg": return line(int(q.get("ch_id", 900)) - 900)[8:12]
    if t == "vod":
        if a == "get_categories": return [{"id": "*", "title": "All"}, {"id": "10", "title": "Фильмы"}, {"id": "11", "title": "Сериалы"}]
        films = [{"id": str(i), "name": n, "category_id": "10", "cmd": f"{HOST}/vod/{i}.mp4", "series": [], "year": "2024", "description": "Для проверки.", "screenshot_uri": "", "added": "2026-12-01 10:00:00"} for i, n in FILMS]
        shows = [{"id": str(i), "name": n, "category_id": "11", "cmd": f"{HOST}/vod/{i}.mp4", "series": s, "has_seasons": 1 if s[0] > 1000 else 0, "year": "2025", "description": "Для проверки.", "screenshot_uri": "", "added": "2026-12-02 10:00:00"} for i, n, s in SHOWS]
        if a == "get_ordered_list":
            rows = films + shows
            if q.get("category") not in (None, "*", ""): rows = [r for r in rows if r["category_id"] == q["category"]]
            if q.get("search"): rows = [r for r in rows if q["search"].lower() in r["name"].lower()]
            return page(rows, q.get("p"))
        if a == "create_link": return {"id": 1, "cmd": f"ffmpeg {HOST}/vod/play.mp4", "error": ""} if q.get("cmd", "").startswith("/media/") else {"id": 1, "cmd": "", "error": "nothing_to_play"}
    return False

class H(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    def log_message(self, f, *a): sys.stderr.write("%s %s\n" % (time.strftime("%H:%M:%S"), f % a)); sys.stderr.flush()
    def out(self, body, kind="application/json", code=200):
        b = body if isinstance(body, bytes) else (json.dumps(body, ensure_ascii=False) if kind == "application/json" else body).encode()
        self.send_response(code); self.send_header("Content-Type", kind); self.send_header("Content-Length", str(len(b))); self.end_headers()
        if self.command != "HEAD": self.wfile.write(b)
    def do_HEAD(self): self.do_GET()
    def do_PUT(self): self.rfile.read(int(self.headers.get("Content-Length") or 0)); self.out({"rev": 1})
    def do_POST(self):
        body = self.rfile.read(int(self.headers.get("Content-Length") or 0)); path = urlparse(self.path).path
        if path == "/api/app/login":
            d = json.loads(body)
            return self.out({"token": "T"}) if (d["login"], d["password"]) == ("demo", "demo") else self.out({"detail": "Неверный логин или пароль"}, code=401)
        self.out({"ok": True})
    def do_GET(self):
        u = urlparse(self.path); q = {k: v[0] for k, v in parse_qs(u.query, keep_blank_values=True).items()}; p = u.path
        if p == "/api/app/config": return self.out({"playlist_url": f"{HOST}/pl.m3u", "portal_url": f"{HOST}/portal.php", "mac": "00:1A:79:00:00:01", "expires": "2030-01-01", "payment_message": "", "epg_url": ""})
        if p.startswith("/api/app/"): return self.out([])
        if p == "/pl.m3u": return self.out(m3u(), "audio/x-mpegurl")
        if p == "/epg.xml": return self.out(xmltv(), "application/xml")
        if p == "/portal.php": return self.out({"js": portal(q)})
        if p.startswith("/live/"): return self.live()
        if p.startswith("/vod/"): return self.file(VIDEO + ".mp4")
        self.out({"detail": "no"}, code=404)
    def live(self):
        size, secs = os.path.getsize(VIDEO + ".ts"), 600
        self.send_response(200); self.send_header("Content-Type", "video/mp2t"); self.send_header("Connection", "close"); self.end_headers(); self.close_connection = True
        if self.command == "HEAD": return
        try:
            with open(VIDEO + ".ts", "rb") as f:
                self.wfile.write(f.read(size // secs * 8 // 188 * 188))
                while (b := f.read(size // secs // 4 // 188 * 188)): self.wfile.write(b); time.sleep(0.25)
        except OSError: pass
    def file(self, path):
        size = os.path.getsize(path); m = re.match(r"bytes=(\d+)-(\d*)", self.headers.get("Range") or ""); a = int(m[1]) if m else 0; b = int(m[2]) if m and m[2] else size - 1
        self.send_response(206 if m else 200); self.send_header("Content-Type", "video/mp4"); self.send_header("Accept-Ranges", "bytes"); self.send_header("Content-Length", str(b - a + 1))
        if m: self.send_header("Content-Range", f"bytes {a}-{b}/{size}")
        self.end_headers()
        if self.command == "HEAD": return
        try:
            with open(path, "rb") as f:
                f.seek(a); left = b - a + 1
                while left > 0 and (d := f.read(min(65536, left))): self.wfile.write(d); left -= len(d)
        except OSError: self.close_connection = True

ThreadingHTTPServer(("0.0.0.0", PORT), H).serve_forever()
