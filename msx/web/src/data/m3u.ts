export interface M3uChannel {
  name: string;
  url: string;
  group: string;
  tvgId: string;
  tvgName: string;
  tvgLogo: string;
  tvgChno: string;
  catchup: string;
  extras: { [k: string]: string };
}

export interface M3uPlaylist {
  channels: M3uChannel[];
  epgUrl: string;
}

function stripBom(text: string): string {
  if (text.charCodeAt(0) === 0xfeff) return text.slice(1);
  return text;
}

function parseAttrs(line: string): { [k: string]: string } {
  var out: { [k: string]: string } = {};
  var re = /([A-Za-z0-9\-]+)="([^"]*)"/g;
  var m: RegExpExecArray | null;
  while ((m = re.exec(line))) out[m[1].toLowerCase()] = m[2];
  return out;
}

export function parseM3u(raw: string): M3uPlaylist {
  var text = stripBom(String(raw || "")).replace(/\r\n/g, "\n").replace(/\r/g, "\n");
  var lines = text.split("\n");
  var channels: M3uChannel[] = [];
  var epgUrl = "";
  var head: { [k: string]: string } = {}; // archive settings for the whole playlist
  var pending: M3uChannel | null = null;
  var seen: { [k: string]: boolean } = {};
  for (var i = 0; i < lines.length; i++) {
    var line = lines[i].replace(/^\s+|\s+$/g, "");
    if (!line) continue;
    if (line.indexOf("#EXTM3U") === 0) {
      var attrs = parseAttrs(line);
      head = attrs;
      epgUrl = attrs["url-tvg"] || attrs["x-tvg-url"] || attrs["tvg-url"] || "";
      continue;
    }
    if (line.indexOf("#EXTGRP:") === 0) {
      if (pending) pending.group = line.slice(8);
      continue;
    }
    if (line.indexOf("#EXTINF:") === 0) {
      var a = parseAttrs(line);
      ["catchup", "catchup-type", "catchup-days", "catchup-source", "catchup-correction"].forEach(function (k) { if (head[k] && a[k] === undefined) a[k] = head[k]; });
      var comma = line.lastIndexOf(",");
      var name = comma >= 0 ? line.slice(comma + 1) : (a["tvg-name"] || "Channel");
      pending = {
        name: name,
        url: "",
        group: a["group-title"] || "",
        tvgId: a["tvg-id"] || "",
        tvgName: a["tvg-name"] || name,
        tvgLogo: a["tvg-logo"] || "",
        tvgChno: a["tvg-chno"] || "",
        catchup: a["catchup"] === "0" || a["catchup"] === "none" ? "" : a["catchup"] || a["catchup-type"] || (a["catchup-source"] ? "default" : "") || (parseInt(a["tvg-rec"] || a["timeshift"] || "0", 10) > 0 ? "shift" : ""),
        extras: a
      };
      continue;
    }
    if (line.charAt(0) === "#") continue;
    if (pending) {
      pending.url = line;
      var key = pending.url + "|" + pending.name;
      if (!seen[key]) {
        seen[key] = true;
        channels.push(pending);
      }
      pending = null;
    }
  }
  return { channels: channels, epgUrl: epgUrl };
}
