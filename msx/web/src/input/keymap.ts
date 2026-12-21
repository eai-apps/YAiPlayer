export type ActionName =
  | "up" | "down" | "left" | "right" | "ok" | "back"
  | "red" | "green" | "yellow" | "blue"
  | "play" | "pause" | "playpause" | "ff" | "rw" | "stop"
  | "chup" | "chdown" | "info" | "digit";

export interface MappedKey {
  action: ActionName;
  digit?: number;
}

export function mapKey(ev: { keyCode: number; key?: string; code?: string }): MappedKey | null {
  var c = ev.keyCode;
  var key = ev.key || "";
  if (c === 38 || key === "ArrowUp") return { action: "up" };
  if (c === 40 || key === "ArrowDown") return { action: "down" };
  if (c === 37 || key === "ArrowLeft") return { action: "left" };
  if (c === 39 || key === "ArrowRight") return { action: "right" };
  if (c === 13 || key === "Enter") return { action: "ok" };
  if (c === 10009 || c === 461 || c === 4 || c === 27 || key === "Escape" || key === "BrowserBack" || key === "Backspace" && false) return { action: "back" };
  if (c === 8 && key === "Backspace") return { action: "back" };
  if (c === 403 || key === "F1" || key === "ColorF0Red") return { action: "red" };
  if (c === 404 || key === "F2" || key === "ColorF1Green") return { action: "green" };
  if (c === 405 || key === "F3" || key === "ColorF2Yellow") return { action: "yellow" };
  if (c === 406 || key === "F4" || key === "ColorF3Blue") return { action: "blue" };
  if (c === 415 || c === 126 || key === "MediaPlay") return { action: "play" };
  if (c === 19 || key === "MediaPause") return { action: "pause" };
  if (key === "MediaPlayPause" || key === " " || c === 10252 || (c === 85 && key !== "u" && key !== "U")) return { action: "playpause" };
  if (c === 417 || c === 127 || key === "MediaFastForward") return { action: "ff" };
  if (key === "MediaRewind" || c === 412 || (c === 89 && key !== "y" && key !== "Y")) return { action: "rw" };
  if (key === "MediaStop" || c === 413 || (c === 90 && key !== "z" && key !== "Z")) return { action: "stop" };
  if (c === 427 || c === 166 || c === 33 || key === "ChannelUp") return { action: "chup" };
  if (c === 428 || c === 167 || c === 34 || key === "ChannelDown") return { action: "chdown" };
  if (c === 457 || key === "Info") return { action: "info" };
  if (c >= 48 && c <= 57) return { action: "digit", digit: c - 48 };
  if (c >= 96 && c <= 105) return { action: "digit", digit: c - 96 };
  return null;
}
