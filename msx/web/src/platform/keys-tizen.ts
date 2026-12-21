export var TIZEN_KEYS = {
  Back: 10009,
  Red: 403,
  Green: 404,
  Yellow: 405,
  Blue: 406,
  Play: 415,
  Pause: 19,
  PlayPause: 10252,
  FastForward: 417,
  Rewind: 412,
  Stop: 413,
  Info: 457,
  ChannelUp: 427,
  ChannelDown: 428
};

export function registerTizenKeys(): void {
  try {
    var w = window as any;
    if (!w.tizen || !w.tizen.tvinputdevice) return;
    var names = ["MediaPlay", "MediaPause", "MediaPlayPause", "MediaFastForward", "MediaRewind", "MediaStop", "ColorF0Red", "ColorF1Green", "ColorF2Yellow", "ColorF3Blue", "ChannelUp", "ChannelDown", "Info"];
    for (var i = 0; i < names.length; i++) {
      try { w.tizen.tvinputdevice.registerKey(names[i]); } catch (e) { /* old firmware */ }
    }
  } catch (e) {
    /* tizen API is optional */
  }
}
