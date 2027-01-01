// The player is for TVs through Media Station X (п.509): an ordinary computer browser gets a note instead.
import { detectPlatform } from "./detect";

var KEY = "yai.tv.gate";

/** True when the page was opened in a computer browser by hand. `?msx=1` comes with the MSX menu, `?service=1` is ours. */
export function outsideMsx(ua: string, host: string, search: string, remembered: boolean, touches?: number): boolean {
  if (remembered || /[?&](msx|service)=1(&|$)/.test(search)) return false;
  if (host === "127.0.0.1" || host === "localhost") return false;
  if (detectPlatform(ua).name !== "desktop") return false;
  // Media Station X also runs on iPhone and iPad; an iPad calls itself a Mac, and only its touch screen tells
  if (/iphone|ipad|ipod/i.test(ua) || (/macintosh/i.test(ua) && (touches || 0) > 1)) return false;
  return !/smart-?tv|hbbtv|vidaa|netcast|googletv|\btv\b/i.test(ua);
}

export function blocked(): boolean {
  var remembered = false;
  try { remembered = localStorage.getItem(KEY) === "1"; } catch (e) { /* private mode */ }
  var out = outsideMsx(navigator.userAgent, location.hostname, location.search, remembered, navigator.maxTouchPoints);
  if (!out && !remembered && /[?&](msx|service)=1(&|$)/.test(location.search)) {
    try { localStorage.setItem(KEY, "1"); } catch (e) { /* private mode */ }
  }
  return out;
}

export function showNote(root: HTMLElement, host: string): void {
  var box = document.createElement("div");
  box.setAttribute("style", "max-width:640px;margin:0 auto;padding:18vh 24px;text-align:center;color:#fff;line-height:1.6;font-size:20px");
  [["YAiPlayer для телевизора", "font-size:34px;font-weight:700"],
   ["Плеер работает на телевизоре через приложение Media Station X.", ""],
   ["На телевизоре: Media Station X → Settings → Start Parameter → Setup, введите адрес:", ""],
   [host, "font-size:28px;font-weight:700"]
  ].forEach(function (line) {
    var p = document.createElement("p");
    p.setAttribute("style", line[1]);
    p.textContent = line[0];
    box.appendChild(p);
  });
  root.appendChild(box);
}
