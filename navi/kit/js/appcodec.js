// @ts-check
// The device's encoder, where the page's engine has none.
//
// A recording is compressed with the browser's decoder and encoder
// (js/compress.js), and the engine of the Android apps has neither
// (measured: no VideoEncoder at all, and with the engine's preference
// forced, not one format, on an emulator and on a Galaxy Tab S8+ alike).
// The device has both. The app lends them (android/…/Transcoder.java):
// the page cuts the recording's picture into pieces at its key pictures,
// each a small MP4 of the stream's own pictures, sends a piece to the app
// over the device's own loopback address, and gets back an MP4 of the same
// stretch, encoded by the device's hardware. The sound never leaves the
// page: it is laid into the recording as it was sent, as everywhere.
//
// A piece holds a little more than its stretch. A broadcast's pictures are
// not sent in the order they are shown: after a key picture come a few
// that are shown before it, and those belong to the stretch before. So a
// piece goes on past the next key picture until the first picture shown
// after that one. The app decodes and encodes all of it, and the page
// keeps what is shown before that key picture: the key picture itself is
// the last the encoder made, and nothing leans on it. (Asked to stop at
// the key picture, Media3 stopped reading there, before the pictures that
// come after it in the stream and are shown before it: two pictures were
// missing at every piece's end.) A piece's own first such pictures are
// left out of it (the piece before has them), which makes its stretch
// begin at its time nought: Media3 will not start anywhere else in a file
// it cannot seek in ("not seekable to start").

import { nalUnits, lengthPrefixed, avcConfig, hevcConfig } from './tsdemux.js';
import { initSegment, fragment, VIDEO_TIMESCALE } from './mp4.js';
import { parseMoov, boxHeader } from './mp4file.js';

/**
 * What the app lends: where its encoder listens, the word it answers to,
 * and the formats the device encodes. Null in a browser, and in an app
 * that has not said so (js/androidapp.js hears the app's `app.codec`).
 * @type {{ port: number, token: string, formats: string[] }|null}
 */
let lentBy = null;
/** @type {(() => void)[]} */
const waiting = [];

export const lent = () => lentBy;

/** The app's word of its encoder; those who asked to be told are told. */
export function lend(said) {
  lentBy = said && said.port && said.token ? { port: Number(said.port), token: String(said.token), formats: Array.isArray(said.formats) ? said.formats.map(String) : [] } : null;
  for (const tell of waiting) tell();
}

/** Called whenever the app says what it lends: the settings then know which formats there are. */
export function whenLent(tell) { waiting.push(tell); }

/**
 * A piece of the stream's picture as an MP4 the app can read.
 * @param {{ pts: number, dts: number, data: Uint8Array, key: boolean }[]} pictures in the stream's order, the first a key picture with its parameter sets
 * @param {{ width: number, height: number }} size
 * @param {number|null} until the time of the key picture the next piece starts from, or null for the stream's end
 * @param {'avc'|'hevc'} [codec] the stream's picture
 * @param {number} [depth] its samples' bits, for H.265's configuration
 * @returns {{ bytes: Uint8Array, length: number|null }|null} null when the first picture has no parameter sets; length is the stretch's, in 90 kHz ticks, null for all of the piece
 */
export function videoPiece(pictures, size, until, codec = 'avc', depth = 8) {
  const priv = codec === 'hevc' ? hevcConfig(nalUnits(pictures[0].data), depth) : avcConfig(nalUnits(pictures[0].data));
  if (!priv) return null;
  const first = pictures[0];
  // Shown before the key picture: the stretch before this one.
  const own = pictures.filter((p) => p.pts >= first.pts);
  // The key picture is shown at nought; a picture's offset from its decoding may then be below nought, which the file's form allows.
  const lead = first.pts - first.dts;
  const samples = own.map((p, i) => ({
    data: lengthPrefixed(nalUnits(p.data)),
    dts: p.dts - first.dts,
    cts: p.pts - p.dts - lead,
    // The last picture lasts as the one before it did: nothing after it says.
    duration: i + 1 < own.length ? Math.max(1, own[i + 1].dts - p.dts) : i ? Math.max(1, p.dts - own[i - 1].dts) : 3600,
    keyframe: p.key,
  }));
  const track = { id: 1, kind: 'video', timescale: VIDEO_TIMESCALE, codec, priv, width: size.width, height: size.height };
  const head = initSegment([track]);
  const body = fragment(1, [{ trackId: 1, samples }]);
  const bytes = new Uint8Array(head.length + body.length);
  bytes.set(head);
  bytes.set(body, head.length);
  return { bytes, length: until === null ? null : until - first.pts };
}

/**
 * What the app made of a piece: its pictures, with their times counted
 * from the stretch's start in 90 kHz ticks, and the encoder's parameter
 * sets, which go into the recording's header and before each piece's first
 * picture (the encoder is started anew for every piece).
 * @param {Uint8Array} mp4
 * @returns {{ priv: Uint8Array, codec: string, width: number, height: number, pictures: { data: Uint8Array, pts: number, key: boolean }[] }}
 */
export function madePictures(mp4) {
  let moov = null;
  for (let at = 0; at + 8 <= mp4.length;) {
    const box = boxHeader(mp4, at);
    if (!box || box.size < 8) break;
    if (box.type === 'moov') moov = mp4.subarray(at, at + box.size);
    at += box.size;
  }
  if (!moov) throw new Error('the app\'s answer has no index');
  const track = parseMoov(moov).tracks.find((t) => t.kind === 'video');
  if (!track || !track.count) throw new Error('the app\'s answer has no picture');
  // The configuration box inside the sample entry: avcC or hvcC, found by its name.
  const entry = track.entry;
  const name = track.format === 'hvc1' || track.format === 'hev1' ? 'hvcC' : 'avcC';
  let priv = null;
  for (let i = 8; i + 8 <= entry.length; i++) {
    if (entry[i + 4] !== name.charCodeAt(0) || entry[i + 5] !== name.charCodeAt(1) || entry[i + 6] !== name.charCodeAt(2) || entry[i + 7] !== name.charCodeAt(3)) continue;
    const size = (entry[i] << 24 | entry[i + 1] << 16 | entry[i + 2] << 8 | entry[i + 3]) >>> 0;
    if (size >= 8 && i + size <= entry.length) { priv = entry.slice(i + 8, i + size); break; }
  }
  if (!priv) throw new Error('the app\'s answer does not say how it is encoded');
  const sets = parameterSets(priv, name === 'hvcC');
  const pictures = [];
  for (let i = 0; i < track.count; i++) {
    let data = mp4.subarray(track.offset[i], track.offset[i] + track.size[i]);
    if (i === 0 && sets.length) {
      const joined = new Uint8Array(sets.length + data.length);
      joined.set(sets);
      joined.set(data, sets.length);
      data = joined;
    } else data = data.slice();
    pictures.push({ data, pts: Math.round((track.dts[i] + track.cts[i] - track.shift) * VIDEO_TIMESCALE / track.timescale), key: Boolean(track.sync[i]) });
  }
  return { priv, codec: name === 'hvcC' ? 'hevc' : 'avc', width: track.width, height: track.height, pictures };
}

/** The parameter sets of a configuration box, each behind its length as a sample holds them. */
function parameterSets(priv, hevc) {
  const out = [];
  const take = (at) => { const n = (priv[at] << 8) | priv[at + 1]; out.push(priv.subarray(at + 2, at + 2 + n)); return at + 2 + n; };
  if (hevc) {
    let at = 23;
    for (let arrays = priv[22]; arrays > 0 && at + 3 <= priv.length; arrays--) {
      let count = (priv[at + 1] << 8) | priv[at + 2];
      at += 3;
      for (; count > 0 && at + 2 <= priv.length; count--) at = take(at);
    }
  } else {
    let at = 6;
    for (let n = priv[5] & 0x1f; n > 0 && at + 2 <= priv.length; n--) at = take(at);
    for (let n = priv[at++]; n > 0 && at + 2 <= priv.length; n--) at = take(at);
  }
  return lengthPrefixed(out);
}

/**
 * A piece sent to the app and its answer.
 * @param {{ port: number, token: string }} app
 * @param {{ bytes: Uint8Array }} piece
 * @param {{ format: string, bitrate: number, signal?: AbortSignal }} how
 */
export async function askApp(app, piece, { format, bitrate, signal }) {
  const url = `http://127.0.0.1:${app.port}/video?token=${app.token}&codec=${format}&bitrate=${Math.round(bitrate)}`;
  // The checker's BodyInit does not know a Uint8Array over any buffer; fetch takes it.
  const res = await fetch(url, { method: 'POST', body: /** @type {BodyInit} */ (/** @type {unknown} */ (piece.bytes)), signal });
  if (!res.ok) throw new Error(`the device's encoder: ${(await res.text()).slice(0, 200) || res.status}`);
  return new Uint8Array(await res.arrayBuffer());
}
