import { S } from "./state";
import { isTv } from "../player/engines";
import { detectPlatform } from "../platform/detect";

/** One unit for the whole interface: large on a TV across the room and still whole in a small window. */
export function applyLook(): void {
  var d = document.documentElement;
  var w = window.innerWidth, hh = window.innerHeight;
  d.style.fontSize = Math.max(11, Math.min(w / 71.1, hh / 40) * S.settings.scale / 100).toFixed(2) + "px";
  var c = detectPlatform().chromium;
  var weak = isTv() || (c !== null && c < 90) || /android/i.test(navigator.userAgent);
  var lite = S.settings.effects === "lite" || (S.settings.effects === "auto" && weak);
  d.classList[lite ? "add" : "remove"]("lite");
  var s = document.getElementById("cue") || document.head.appendChild(document.createElement("style"));
  s.id = "cue";
  s.textContent = "::cue{font-size:" + S.settings.subSize / 100 * 4.4 + "vh;background:rgba(0,0,0,.55);color:#fff}";
}
