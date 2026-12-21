import http from "node:http";
import fs from "node:fs";
import path from "node:path";
import zlib from "node:zlib";
import { fileURLToPath } from "node:url";

const dir = path.dirname(fileURLToPath(import.meta.url));
const m3u = fs.readFileSync(path.join(dir, "fixtures", "dirty.m3u"));
const xml = fs.readFileSync(path.join(dir, "fixtures", "sample.xmltv"));
const mailbox = {};

const server = http.createServer((req, res) => {
  res.setHeader("Access-Control-Allow-Origin", "*");
  res.setHeader("Access-Control-Allow-Headers", "*");
  if (req.method === "OPTIONS") {
    res.writeHead(204);
    res.end();
    return;
  }
  if (req.url === "/playlist.m3u") {
    res.writeHead(200, { "Content-Type": "audio/x-mpegurl" });
    res.end(m3u);
    return;
  }
  if (req.url === "/epg.xml") {
    res.writeHead(200, { "Content-Type": "application/xml" });
    res.end(xml);
    return;
  }
  if (req.url === "/epg.xml.gz") {
    res.writeHead(200, { "Content-Type": "application/gzip" });
    res.end(zlib.gzipSync(xml));
    return;
  }
  if (req.url === "/broken.xml") {
    res.writeHead(200, { "Content-Type": "application/xml" });
    res.end("<tv><programme start=");
    return;
  }
  if (req.url === "/empty.m3u") {
    res.writeHead(200, { "Content-Type": "audio/x-mpegurl" });
    res.end("#EXTM3U\n");
    return;
  }
  if (req.url === "/missing.ts") {
    res.writeHead(404);
    res.end("no");
    return;
  }
  if (req.url && req.url.indexOf("/player_api.php") === 0) {
    const u = new URL(req.url, "http://127.0.0.1");
    const action = u.searchParams.get("action") || "";
    res.writeHead(200, { "Content-Type": "application/json" });
    if (action === "get_vod_streams") {
      res.end(JSON.stringify([{ stream_id: 9, name: "Film A", year: "2020", rating: "7.1", plot: "Plot", container_extension: "mp4" }]));
    } else if (action === "get_series") {
      res.end(JSON.stringify([{ series_id: 1, name: "Show A" }]));
    } else {
      res.end(JSON.stringify([{ stream_id: 1, name: "XT One", category_id: "1", epg_channel_id: "one", num: 1, tv_archive: 1 }]));
    }
    return;
  }
  if (req.url && req.url.indexOf("/stalker/") === 0) {
    res.writeHead(200, { "Content-Type": "application/json" });
    res.end(JSON.stringify({ token: "t", channels: [{ id: "1", name: "P1", cmd: "http://127.0.0.1:4190/missing.ts" }], items: [], url: "http://127.0.0.1:4190/missing.ts" }));
    return;
  }
  if (req.url && req.url.indexOf("/pair/mailbox") === 0) {
    const u = new URL(req.url, "http://127.0.0.1");
    const pin = u.searchParams.get("pin") || "";
    if (req.method === "POST") {
      let body = "";
      req.on("data", (c) => { body += c; });
      req.on("end", () => {
        try { mailbox[pin] = JSON.parse(body || "{}"); } catch { mailbox[pin] = {}; }
        res.writeHead(200, { "Content-Type": "application/json" });
        res.end(JSON.stringify({ ok: true }));
      });
      return;
    }
    res.writeHead(200, { "Content-Type": "application/json" });
    res.end(JSON.stringify(mailbox[pin] || {}));
    return;
  }
  res.writeHead(404);
  res.end("no");
});

server.listen(4190, "127.0.0.1", () => {
  console.log("mock server on 4190");
});
