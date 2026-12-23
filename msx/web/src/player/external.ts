import { L } from "../app/i18n";

// ExoPlayer, MPV and VLC are separate programs: a page cannot contain them, but it can hand them the stream.
export interface Ext { id: string; name: string; note: string; open: (url: string, title: string) => void }

function go(u: string): void {
  var a = document.createElement("a");
  a.href = u;
  a.style.display = "none";
  document.body.appendChild(a);
  a.click();
  document.body.removeChild(a);
}
export function intent(url: string, title: string, pkg: string): string {
  var m = /^([a-z]+):\/\/(.*)$/i.exec(url);
  if (!m) return url;
  return "intent://" + m[2].replace(/#/g, "%23") + "#Intent;scheme=" + m[1] + ";action=android.intent.action.VIEW;type=video/*;" + (pkg ? "package=" + pkg + ";" : "") + "S.title=" + encodeURIComponent(title) + ";end";
}
export function m3uFile(url: string, title: string): string { return "#EXTM3U\n#EXTINF:-1," + title.replace(/[\r\n]+/g, " ") + "\n" + url + "\n"; }
function save(url: string, title: string): void {
  var href = URL.createObjectURL(new Blob([m3uFile(url, title)], { type: "audio/x-mpegurl" }));
  var a = document.createElement("a");
  a.href = href;
  a.download = "YAiPlayer.m3u";
  document.body.appendChild(a);
  a.click();
  document.body.removeChild(a);
  setTimeout(function () { URL.revokeObjectURL(href); }, 10000);
}

export function platform(): "android" | "ios" | "tv" | "pc" {
  var u = navigator.userAgent;
  if (/android/i.test(u) && !/tizen|web0?s/i.test(u)) return "android";
  if (/iphone|ipad|ipod|apple ?tv/i.test(u)) return "ios";
  if (/tizen|web0?s|smart-?tv|netcast|hbbtv/i.test(u)) return "tv";
  return "pc";
}

export function externals(): Ext[] {
  var p = platform();
  var app = L("приложение на этом устройстве", "app on this device", "App auf diesem Gerät");
  if (p === "android") return [
    ["just", "Just Player (ExoPlayer)", "com.brouken.player"], ["mpv", "MPV", "is.xyz.mpv"], ["vlc", "VLC", "org.videolan.vlc"],
    ["mx", "MX Player", "com.mxtech.videoplayer.ad"], ["mxpro", "MX Player Pro", "com.mxtech.videoplayer.pro"], ["any", L("Выбрать из списка", "Choose from a list", "Aus Liste wählen"), ""]
  ].map(function (x) { return { id: x[0], name: x[1], note: app, open: function (u: string, t: string) { go(intent(u, t, x[2])); } }; });
  if (p === "ios") return [
    { id: "vlc", name: "VLC", note: app, open: function (u) { go("vlc-x-callback://x-callback-url/stream?url=" + encodeURIComponent(u)); } },
    { id: "infuse", name: "Infuse", note: app, open: function (u) { go("infuse://x-callback-url/play?url=" + encodeURIComponent(u)); } }
  ];
  if (p === "pc") return [
    { id: "file", name: L("MPV, VLC или PotPlayer", "MPV, VLC or PotPlayer", "MPV, VLC oder PotPlayer"), note: L("скачает файл .m3u, он откроется в плеере по умолчанию", "saves an .m3u file for your default player", "speichert eine .m3u-Datei für Ihren Player"), open: save },
    { id: "pot", name: "PotPlayer", note: L("запустит сразу, если установлен", "starts at once if installed", "startet direkt, falls installiert"), open: function (u) { go("potplayer://" + u); } },
    { id: "iina", name: "IINA (Mac, MPV)", note: L("запустит сразу, если установлен", "starts at once if installed", "startet direkt, falls installiert"), open: function (u) { go("iina://weblink?url=" + encodeURIComponent(u)); } }
  ];
  return [];
}
