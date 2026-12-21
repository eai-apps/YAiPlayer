export interface Caps {
  mse: boolean;
  nativeHls: boolean;
  h264: boolean;
  hevc: boolean;
  aac: boolean;
  ac3: boolean;
  eac3: boolean;
  vp9: boolean;
  av1: boolean;
}

function mseType(type: string): boolean {
  try {
    var ms = (window as any).MediaSource || (window as any).WebKitMediaSource;
    if (!ms || !ms.isTypeSupported) return false;
    return !!ms.isTypeSupported(type);
  } catch (e) {
    return false;
  }
}

export function detectCaps(video?: HTMLVideoElement): Caps {
  var v = video || document.createElement("video");
  var nativeHls = false;
  try {
    var t = v.canPlayType("application/vnd.apple.mpegurl");
    nativeHls = t === "probably" || t === "maybe";
  } catch (e) { nativeHls = false; }
  return {
    mse: !!((window as any).MediaSource || (window as any).WebKitMediaSource),
    nativeHls: nativeHls,
    h264: mseType('video/mp4; codecs="avc1.42E01E"'),
    hevc: mseType('video/mp4; codecs="hvc1.1.6.L93.B0"'),
    aac: mseType('audio/mp4; codecs="mp4a.40.2"'),
    ac3: mseType('audio/mp4; codecs="ac-3"'),
    eac3: mseType('audio/mp4; codecs="ec-3"'),
    vp9: mseType('video/webm; codecs="vp9"'),
    av1: mseType('video/mp4; codecs="av01.0.05M.08"')
  };
}

export function pickEngine(url: string, caps: Caps, contentType?: string): "native" | "hls" | "ts" {
  var u = (url || "").toLowerCase();
  var ct = (contentType || "").toLowerCase();
  if (u.indexOf(".m3u8") >= 0 || ct.indexOf("mpegurl") >= 0) {
    if (caps.nativeHls) return "native";
    return "hls";
  }
  if (u.indexOf(".ts") >= 0 || ct.indexOf("mp2t") >= 0 || ct.indexOf("mpegts") >= 0) return "ts";
  return "native";
}
