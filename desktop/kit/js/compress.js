// @ts-check
// A recording compressed: its picture decoded and encoded again, smaller.
//
// A recording is the stream as the provider sends it, six megabits a
// second for a 1080-line channel when measured, 2.8 GB an hour. Asked for
// in Settings, the picture is encoded again with the browser's own encoder
// (WebCodecs: H.264, H.265, VP9 or AV1, whichever of them the browser and
// the computer have), and the result is an MP4.
//
// It is done behind the recording, not in its way: the recorder writes the
// stream to disk in parts as it always has (js/recorder.js), and each part
// is read back from there, compressed and then deleted. A computer too
// slow to keep up falls behind and finishes after the programme has ended;
// no picture is dropped for it, and what the disk holds meanwhile is the
// part of the stream not yet reached. Measured on an M1 Max, a 1080-line
// channel at 50 pictures a second is encoded at three to seven times its
// own speed by every one of the four.
//
// The sound is not touched: its frames are cut from the stream and laid
// into the MP4 as they are, every sound track with its language. What an
// MP4 cannot hold is left out, which is subtitles sent as pictures and
// teletext.
//
// One thing is added. A browser decodes neither AC-3 nor E-AC-3, so a
// recording with only such sound played silent in the player itself,
// though VLC heard it. Each such track gets a second one beside it, the
// same sound in stereo as the browser's own encoder makes it (AAC, Opus
// in Firefox; js/transcode.js, which the player already uses for films).
// The track as it was sent stays the first of the two: a player that
// reads it takes it, 5.1 and all, and a browser takes the one it can.
//
// An interlaced picture (3 of 27 real channels asked were) is sent as two
// fields, each a picture of its own in the stream. The two are joined
// before the decoder, which hands them woven into one picture. Most of
// what such channels send is not interlaced at all (films, animation: both
// real samples scored as progressive throughout), and the woven picture is
// then whole. Where the fields really are a fiftieth of a second apart,
// whatever moves is a comb, which is measured on every picture (combScore),
// and a combed picture is encoded from one of its fields, stretched back
// to its height. Firefox decodes these channels; Chrome's decoders do not
// (measured: the graphics card's refuses them, the browser's own gives up
// after a picture or two, fields joined or not). A browser whose decoders
// have not handed a steady run of pictures by the fourth start gets
// FFmpeg's instead (js/ffvideo.js, wasm in a worker), and the stream is
// read again from its beginning with that: nothing of it has been deleted
// before the file's header is written, which waits for that steady run.
// MPEG-2, which no browser decodes, has FFmpeg's decoder from its first
// picture.
//
// Some pictures are kept as they were sent, and the recording then stays
// a transport stream (`kept`):
//   - one that cannot be decoded, or a sample depth the chosen
//     encoder does not have (a 10-bit HDR picture and H.264);
//   - a sound none of which can be laid into an MP4.
// That is known at the first picture, before anything has been deleted.
//
// The same course plays a channel the browser does not show (js/softplay.js):
// asked to `play`, the stream comes as it is broadcast, FFmpeg's decoder
// is used from the first picture, the encoder is told to keep pace, and
// one sound track is laid in, in a form the browser plays.
//
// Asked for an MP4 without compressing (`COPY`), the picture is not decoded
// at all: it is laid into the file as it was sent, as the sound is, which
// takes next to no processing power and loses nothing. A file is written
// up to a key picture at a time, and the stream before that one deleted, so
// that one gone on with after its tab was closed has every picture once.
//
// In the Android apps the engine has no decoder or encoder for the page at
// all, and the device's own are borrowed (`app`, js/appcodec.js): the
// picture goes to the app a piece at a time, ten seconds from one key
// picture to another, and comes back encoded by the device's hardware.
// Everything else is as above: the sound, the file, its state.
//
// The encoder's parameter sets are in the stream itself (Annex B) as well
// as in the file's header, so an encoder that had to be started again, in
// the middle of a recording or after the tab was closed, goes on in the
// same file: the state after every part is kept with the recording, and
// what was left is compressed when a player is next open.

import { TsDemuxer, FrameSplitter, SOUND_CODECS, pictureInfo, nalUnits, lengthPrefixed, avcConfig, hevcConfig } from './tsdemux.js';
import { initSegment, fragment, decodeTimes, durations, VIDEO_TIMESCALE } from './mp4.js';
import { AudioTranscoder, RATE as STEREO_RATE } from './transcode.js';
import { SoftDecoder, SOFT_CODECS, softDecoding } from './ffvideo.js';
import { videoPiece, madePictures, askApp, lent } from './appcodec.js';

export const FORMATS = ['h264', 'hevc', 'vp9', 'av1'];
/** Not a codec but the picture as it was sent, in an MP4. Every browser can, having nothing to encode. */
export const COPY = 'mp4';
export const QUALITIES = ['high', 'medium', 'low'];
/** The formats by the names they are known by; the same in every language. */
export const FORMAT_NAMES = { h264: 'H.264', hevc: 'H.265 (HEVC)', vp9: 'VP9', av1: 'AV1' };

const SECOND = VIDEO_TIMESCALE;
// A key picture this often: where a player can seek to.
const KEY_EVERY_US = 4e6;
// Chunks waiting in the decoder or the encoder before more are fed: each
// decoded picture is three megabytes of memory at 1080 lines.
const QUEUE = 6;
// A decoder or an encoder that fails is started again this many times, the
// second half of them without the graphics card.
const TRIES = 4;
// A piece of the picture sent to the app's encoder is this long at least,
// from a key picture to the first one after it: what is lost when the app
// is closed in the middle is a piece at most.
const PIECE = 10 * VIDEO_TIMESCALE;
// Pictures in a row from one start of the decoder before it is trusted:
// Chrome's hands one or two of a channel sent as fields and then gives up,
// at every start, and a file was made of those few before this.
const STEADY = 25;

/**
 * Where a run of pictures may be cut, by each one's time in the order they
 * are decoded: at a picture before which nothing is shown later than it or
 * what follows it. An encoder may give a picture ahead of those shown
 * before it (B pictures, Firefox on Linux). Cut among them, the times each
 * is decoded at went back at the cut, or one fragment held a picture from
 * the middle of the next: Firefox then threw away what came up to the next
 * key picture, and the channel stopped in a hole.
 * @param {number[]} pts
 * @returns {boolean[]}
 */
export function wholeCuts(pts) {
  const cuts = new Array(pts.length).fill(false);
  const latest = [];
  pts.forEach((at, i) => latest.push(i ? Math.max(latest[i - 1], at) : at));
  let least = Infinity;
  for (let i = pts.length - 1; i >= 0; i--) {
    least = Math.min(least, pts[i]);
    cuts[i] = i === 0 || latest[i - 1] < least;
  }
  return cuts;
}

/** 90 kHz ticks as the microseconds WebCodecs counts in, and back, exactly. */
const micros = (ticks) => Math.round(ticks * 100 / 9);
const ticks = (us) => Math.round(us * 9 / 100);

/**
 * The encoder's codec string for a picture: the level by its size and
 * rate, the profile by its sample depth. Null where the format has no
 * such depth.
 * @param {string} format @param {number} width @param {number} height @param {number} fps @param {number} [depth]
 */
export function encoderCodec(format, width, height, fps, depth = 8) {
  const px = width * height;
  const fast = fps > 31;
  const step = px <= 1280 * 720 ? (fast ? 1 : 0) : px <= 1920 * 1088 ? (fast ? 2 : 1) : fast ? 4 : 3;
  const deep = depth > 8;
  if (format === 'h264') return deep ? null : `avc1.6400${['1f', '28', '2a', '33', '34'][step]}`;
  if (format === 'hevc') return `hvc1.${deep ? '2.4' : '1.6'}.L${[93, 120, 123, 150, 153][step]}.B0`;
  if (format === 'vp9') return `vp09.${deep ? '02' : '00'}.${[31, 40, 41, 50, 51][step]}.${deep ? '10' : '08'}`;
  if (format === 'av1') return `av01.0.${['05', '08', '09', '12', '13'][step]}M.${deep ? '10' : '08'}`;
  return null;
}

// Bits a second for a 1080-line picture at 25 a second in H.264, and what
// the newer codecs need of that for the same picture.
const BASE = { high: 4.0e6, medium: 2.6e6, low: 1.7e6 };
const THRIFT = { h264: 1, hevc: 0.65, vp9: 0.7, av1: 0.6 };
// And the most of the source's own bit rate each quality may take: a
// channel sent thin already (2.4 megabits measured on one) came out larger
// than it went in before this.
const SHARE = { high: 0.75, medium: 0.6, low: 0.45 };

/**
 * The bit rate asked of the encoder: by the picture's size and rate, less
 * than in proportion (a picture twice as large is not twice as hard), and
 * never more than the quality's share of what the source itself takes.
 * @param {string} format @param {string} quality @param {number} width @param {number} height @param {number} fps
 * @param {number} [source] the source picture's own bits a second, when known
 */
export function targetBitrate(format, quality, width, height, fps, source = 0) {
  const thrift = THRIFT[format] || 1;
  const size = (width * height / (1920 * 1080)) ** 0.75;
  const rate = (Math.max(10, fps) / 25) ** 0.5;
  const wanted = (BASE[quality] || BASE.medium) * thrift * size * rate;
  return Math.round(source > 0 ? Math.min(wanted, source * (SHARE[quality] || SHARE.medium) * thrift) : wanted);
}

// The sound a browser does not decode, by the name the wasm decoder knows it by.
// As it was sent, pictures held at most without a key picture among them: twenty seconds of fifty a second.
const COPY_HELD = 1000;
// Pictures from an encoder held for one shown earlier, at most: far more than any encoder reorders.
const REORDER_HELD = 100;
// No encoder here holds a picture back behind more than this many (H.264's own limit).
const REORDER_MOST = 16;
const STEREO = { ac3: 'A_AC3', eac3: 'A_EAC3' };

/** @type {Promise<string[]>|null} */
let supported = null;

/** The formats this browser can encode on this computer, asked once. */
export function compressFormats() {
  // The Android apps: what the device encodes, said by the app.
  const app = lent();
  if (app) return Promise.resolve(app.formats.filter((f) => f === 'h264' || f === 'hevc'));
  supported ||= (async () => {
    if (typeof VideoEncoder === 'undefined' || typeof VideoDecoder === 'undefined') return [];
    const out = [];
    for (const format of FORMATS) {
      const config = { codec: /** @type {string} */ (encoderCodec(format, 1280, 720, 25)), width: 1280, height: 720, bitrate: 2e6, framerate: 25 };
      if (await VideoEncoder.isConfigSupported(config).then((r) => r.supported === true, () => false)) out.push(format);
    }
    return out;
  })();
  return supported;
}

/* --------------------------------------------- the codecs' header boxes */

const u8 = (...values) => new Uint8Array(values);
function joined(parts) {
  let size = 0;
  for (const p of parts) size += p.length;
  const out = new Uint8Array(size);
  let at = 0;
  for (const p of parts) { out.set(p, at); at += p.length; }
  return out;
}
const sized = (nal) => joined([u8(nal.length >> 8, nal.length & 0xff), nal]);

/** av1C: the fixed fields, then the sequence header found in a key picture. */
function av1Config(data, codec, depth) {
  let header = new Uint8Array(0);
  for (let at = 0; at < data.length;) {
    const start = at;
    const first = data[at++];
    if (first & 4) at++;
    let size = data.length - at;
    if (first & 2) {
      size = 0;
      for (let shift = 0; shift < 35; shift += 7) { const byte = data[at++]; size |= (byte & 0x7f) << shift; if (!(byte & 0x80)) break; }
    }
    if (((first >> 3) & 0x0f) === 1) header = data.slice(start, at + size);
    at += size;
  }
  return joined([u8(0x81, Number(codec.split('.')[2].slice(0, 2)), (depth > 8 ? 0x40 : 0) | 0x0c, 0), header]);
}

// A decoded picture's colours as the numbers a file names them by.
const PRIMARIES = { bt709: 1, bt470bg: 5, smpte170m: 6, bt2020: 9, smpte432: 12 };
const TRANSFER = { bt709: 1, smpte170m: 6, linear: 8, 'iec61966-2-1': 13, pq: 16, hlg: 18 };
const MATRIX = { rgb: 0, bt709: 1, bt470bg: 5, smpte170m: 6, 'bt2020-ncl': 9 };

function colourOf(space) {
  const p = PRIMARIES[space?.primaries], tr = TRANSFER[space?.transfer], m = MATRIX[space?.matrix];
  return p && tr && m !== undefined ? [p, tr, m, space.fullRange ? 1 : 0] : null;
}

/* ------------------------------------------------------ interlaced pictures */

// How alike a picture's neighbouring lines are, against lines two apart:
// in a whole picture a line is most like the one next to it (0.5 to 0.7
// measured on four real channels, never above 0.8), in a combed one like
// the next of its own field (2.6 at the median of a stream made
// interlaced, seldom below 1).
const COMBED = 1;

/**
 * Measured on the picture's light alone. A picture in red, green and blue
 * (what Firefox's decoder hands) has its light worked out from the three:
 * measured on the green, the colour's half-height lines came into it, and
 * a stream made interlaced scored 0.94 at the median where its light
 * scores 2, so nearly half of its combed pictures went unseen.
 * @param {Uint8Array} bytes a plane of the picture, or a band of it
 * @param {number} offset where it begins @param {number} stride bytes from a line to the next
 * @param {number} width bytes of a line to look at @param {number} rows
 * @param {number} [step] every this many bytes
 * @param {number} [red] for four bytes a pixel, where the red is of a pixel's first three (0 or 2); -1 for a plane of light
 */
export function combScore(bytes, offset, stride, width, rows, step = 8, red = -1) {
  const blue = 2 - red;
  const light = red < 0
    ? (/** @type {number} */ i) => bytes[i]
    : (/** @type {number} */ i) => bytes[i + red] * 77 + bytes[i + 1] * 150 + bytes[i + blue] * 29;
  let near = 0, far = 0;
  for (let y = 0; y + 2 < rows; y += 2) {
    const a = offset + y * stride, b = a + stride, c = b + stride;
    for (let x = 0; x + 3 < width; x += step) {
      const top = light(a + x);
      near += Math.abs(top - light(b + x));
      far += Math.abs(top - light(c + x));
    }
  }
  return near / (far + 1);
}

/** Bytes a line and lines of each plane of a picture, by its format; null for one not read here. */
function planesOf(format, width, height) {
  if (format === 'I420') return [[width, height], [width / 2, height / 2], [width / 2, height / 2]];
  if (format === 'NV12') return [[width, height], [width, height / 2]];
  if (/^(RGB|BGR)[AX]$/.test(format || '')) return [[width * 4, height]];
  return null;
}

/**
 * A woven picture as it should be encoded: itself where its fields make a
 * whole, its top field where they are a comb: every other line, as a
 * picture of half the height to be shown at the whole height. The picture
 * is read whole and its middle third looked at, and what is encoded is
 * made of the very bytes that were read: in Firefox a picture read back
 * is softer than the one the encoder would be given straight from the
 * decoder, and measured on the one, nearly half of the combed pictures of
 * a stream made for the test were encoded from the other with their comb.
 * A picture that cannot be read is handed on as it is.
 * @param {VideoFrame} frame
 */
async function unwoven(frame) {
  const rect = frame.visibleRect;
  const planes = rect && planesOf(frame.format, rect.width, rect.height);
  if (!rect || !planes || rect.width % 2 || rect.height < 48) return frame;
  try {
    const src = new Uint8Array(frame.allocationSize());
    const layout = await frame.copyTo(src);
    const [bytes, rows] = planes[0];
    const third = Math.floor(rows / 6) * 2;
    const rgb = planes.length === 1;
    const score = combScore(src, layout[0].offset + third * layout[0].stride, layout[0].stride, bytes, third, rgb ? 32 : 8, rgb ? (/^BGR/.test(frame.format || '') ? 2 : 0) : -1);
    const about = {
      format: /** @type {VideoPixelFormat} */ (frame.format), codedWidth: rect.width,
      displayWidth: frame.displayWidth, displayHeight: frame.displayHeight,
      timestamp: frame.timestamp, duration: frame.duration ?? undefined, colorSpace: frame.colorSpace,
    };
    let picture;
    if (score <= COMBED) picture = new VideoFrame(src, { ...about, codedHeight: rect.height, layout });
    else {
      const lines = (n) => n - (n % 2);
      const out = new Uint8Array(planes.reduce((sum, [width, height]) => sum + width * lines(height) / 2, 0));
      const places = [];
      let at = 0;
      planes.forEach(([width, height], i) => {
        const { offset, stride } = layout[i];
        places.push({ offset: at, stride: width });
        for (let row = 0; row < lines(height); row += 2) {
          out.set(src.subarray(offset + row * stride, offset + row * stride + width), at);
          at += width;
        }
      });
      picture = new VideoFrame(out, { ...about, codedHeight: lines(rows) / 2, layout: places });
    }
    frame.close();
    return picture;
  } catch (err) {
    console.warn('[iptv] compressing: a picture could not be read for its fields', err);
    return frame;
  }
}

/* --------------------------------------------------------- the compressor */

/**
 * @typedef {object} CompressState what is kept with the recording after every part
 * @property {number} next the first part of the stream not yet compressed and deleted
 * @property {number} parts compressed parts written
 * @property {number} seq the MP4's fragments so far
 * @property {number} raw bytes of the stream compressed
 * @property {number} bytes bytes written
 * @property {number} end where the picture's time has got to, in 90 kHz ticks
 * @property {boolean} started the file's header is written: its tracks are fixed
 * @property {boolean} done
 * @property {number|null} [shift] with the app's encoder, or the picture as it was sent: what is taken off the stream's times, kept so that a compressing gone on with stands where it stood
 * @property {number} [shown] likewise: the time of the last picture written
 * @property {{ id: number, pid: number, kind: string, next: number|null, rate: number, stereo?: number }[]} tracks the sound tracks; `stereo` is the id of the one added for a browser
 *
 * @typedef {object} PartIo
 * @property {(index: number) => Promise<Uint8Array>} read a part of the stream
 * @property {(index: number, chunks: Uint8Array[]) => Promise<void>} write a compressed part
 * @property {(index: number) => Promise<void>} remove a part of the stream
 */

export class Compressor {
  /**
   * @param {{ format: string, quality: string, io: PartIo, saved?: CompressState|null, onProgress?: (state: CompressState) => Promise<any>|void, play?: { sound: (codec: string) => boolean }|null, app?: { port: number, token: string }|null }} how
   *   play: for showing the stream as it comes (js/softplay.js); `sound` says which of a stream's sound the browser plays as it is
   *   app: the device's encoder in the Android apps (js/appcodec.js), in place of the browser's decoder and encoder
   */
  constructor({ format, quality, io, saved = null, onProgress = () => {}, play = null, app = null }) {
    this.play = play;
    this.copy = format === COPY;
    this.app = this.copy ? null : app;
    this.format = format;
    this.quality = quality;
    this.io = io;
    this.onProgress = onProgress;
    /** @type {CompressState} */
    this.s = saved ? { ...saved, tracks: saved.tracks.map((x) => ({ ...x })) }
      : { next: 0, parts: 0, seq: 0, raw: 0, bytes: 0, end: 0, started: false, done: false, tracks: [] };
    /** @type {any[]|null} the tracks of the file's header, once it is written */
    this.header = null;
    /** @type {string|null} why the recording is kept as it was sent */
    this.kept = null;
    /** @type {Error|null} what stopped the compressing for now */
    this.fatal = null;
    this.stopped = false;
    /** FFmpeg's decoder in place of the browser's (again); from the start for a stream that is played, which came here because the browser's did not show it. */
    this.soft = Boolean(play);
    /** Which reading of the stream this is: what an earlier one left under way is told from it. */
    this.pass = 0;
    this.begin();
  }

  /**
   * Everything of one reading of the stream, as it is before the first
   * part: at the start, and when the stream is read again from its
   * beginning with the other decoder (again).
   */
  begin() {
    this.demux = new TsDemuxer();
    this.raw = this.s.raw;
    /** The size of each part read, by its number: what `raw` is when only some of them are done with. */
    this.sizes = new Map();
    this.partNow = this.s.next;
    this.readTo = this.s.next;
    /** Parts read but not yet deletable: nothing is deleted before the header is written. */
    this.held = [];

    // The picture.
    this.videoPid = -1;
    this.videoCodec = '';
    this.depth = 8;
    /** @type {number|null} what is taken off the stream's times; unknown until a key picture after a break */
    // With the app's encoder a compressing gone on with keeps its times,
    // and begins at the first key picture after the last picture written:
    // the pieces end at key pictures, so nothing is lost and nothing is
    // there twice.
    this.shift = (this.app || this.copy) && this.s.started && typeof this.s.shift === 'number' ? this.s.shift : null;
    this.shown = this.s.shown ?? -1;
    /** The file is gone on with where it ended, with nothing missing between. */
    this.goingOn = this.copy && this.shift !== null;
    this.needKey = true;
    /** The time of the picture the decoder started from: nothing shown before it is decoded. */
    this.entry = 0;
    this.lastDts = -1;
    /** As it was sent (COPY): the earliest a picture may be decoded, the ones before it written. */
    this.nextDts = 0;
    this.tick = 3600;
    this.vNext = this.s.end;
    this.sourceRate = 0;
    /** @type {{ pts: number, dts: number, data: Uint8Array, key: boolean, part: number }[]} the pictures of the piece being gathered for the app's encoder, each with the part of the stream it came in */
    this.stretch = [];
    /** Where in `stretch` the key picture stands that the next piece starts from; -1 before it has come. */
    this.nextKey = -1;
    this.lending = Promise.resolve();
    this.piecesWaiting = 0;
    /** @type {number[]} the part each piece at the app begins in, oldest first */
    this.piecesFrom = [];
    /** @type {{ width: number, height: number }|null} */
    this.sourceSize = null;
    /** @type {VideoDecoder|SoftDecoder|null} */
    this.decoder = null;
    this.decoderCodec = '';
    this.decodeFails = 0;
    /** Pictures since the decoder was started, and whether it has ever handed STEADY in a row. */
    this.run = 0;
    this.steady = false;
    /** What the sequence's parameters said, for reading the slices after them (pictureInfo). */
    this.seq = {};
    /** @type {{ unit: import('./tsdemux.js').TsUnit, info: ReturnType<typeof pictureInfo> }|null} a first field waiting for its second */
    this.half = null;
    /** The picture is sent as fields: each is looked at for a comb before it is encoded (woven). */
    this.interlaced = false;
    this.fields = Promise.resolve();
    this.fieldsWaiting = 0;
    /** @type {VideoEncoder|null} */
    this.encoder = null;
    this.encoderCodec = '';
    this.encodeFails = 0;
    this.size = [0, 0];
    /** @type {VideoFrame[]|null} pictures that came while the encoder was changed for another size */
    this.waiting = null;
    this.lastKeyUs = -Infinity;
    this.lastUs = -Infinity;
    this.forceKey = true;
    /** @type {{ data: Uint8Array, pts: number, key: boolean, dts?: number, part?: number }[]} */
    this.pictures = [];
    /** @type {object|null} the picture's track of the header */
    this.videoTrack = null;
    /** @type {number[]|null} */
    this.colour = null;

    // The sound, by the stream's pid.
    /** @type {Map<number, { id: number, pid: number, codec: string, language: string, split: FrameSplitter, head: import('./tsdemux.js').FrameHead|null, next: number|null, samples: { data: Uint8Array, dts: number, duration: number }[], stereo: { id: number, coder: AudioTranscoder|null, work: Promise<any>, samples: object[] }|null }>} */
    this.sound = new Map();
  }

  /** One part of the stream, read from the disk, compressed and deleted. False when there is no going on. */
  async part(index) {
    if (this.over) return false;
    const pass = this.pass;
    const bytes = await this.io.read(index);
    this.raw += bytes.length;
    this.sizes.set(index, bytes.length);
    this.partNow = index;
    const units = this.demux.push(bytes);
    this.measure(units);
    for (const unit of units) {
      this.unit(unit);
      if (this.over) return false;
      if (this.busy()) await this.room();
      // The stream is being read again from its beginning (again): this part is not gone on with.
      if (this.pass !== pass) return true;
    }
    this.held.push(index);
    this.readTo = index + 1;
    await this.commit(index + 1, false);
    return !this.over;
  }

  /**
   * The source picture's own bit rate, from a whole part of the stream
   * before its first picture is decoded: the encoder is told its rate once.
   * @param {import('./tsdemux.js').TsUnit[]} units
   */
  measure(units) {
    if (this.sourceRate) return;
    const pid = this.demux.tracks.find((x) => x.kind === 'video')?.pid;
    let bytes = 0, from = -1, to = -1;
    for (const u of units) {
      if (u.pid !== pid || u.dts === null) continue;
      bytes += u.data.length;
      if (from < 0) from = u.dts;
      to = u.dts;
    }
    if (to - from >= SECOND && to - from < 120 * SECOND) this.sourceRate = bytes * 8 * SECOND / (to - from);
  }

  /** Every part before `count` that has not been read, one after another. */
  async through(count) {
    while (!this.over && this.readTo < count) await this.part(this.readTo);
  }

  /**
   * The stream has ended: what the codecs still hold is brought out and
   * written.
   * @param {number} [count] the stream's parts, for reading it again from its beginning
   */
  async finish(count = this.readTo) {
    for (;;) {
      await this.through(count);
      if (this.over) return false;
      // The picture cut off by the stream's end is not a whole one; the
      // sound's frames are whole or not there.
      for (const unit of this.demux.flush()) if (unit.pid !== this.videoPid) this.unit(unit);
      if (this.app) this.sendStretch();
      await this.lending;
      await this.decoder?.flush().catch(() => {});
      await this.fields;
      await this.encoder?.flush().catch(() => {});
      if (this.over) return false;
      if (this.readTo < count) continue;                     // read again meanwhile
      // Not one picture came out of it, or only the few of a decoder that
      // kept giving up: the other decoder, or nothing to make a file of.
      if (this.s.started || (this.pictures.length && (this.steady || !this.decodeFails))) break;
      if (this.pictures.length && this.again()) continue;
      this.keep(this.pictures.length ? 'picture' : 'empty');
      return false;
    }
    await this.commit(this.readTo, true);
    this.close();
    return true;
  }

  /** What MediaSource is asked for, for the file begun: its picture's codec and its sound's. Empty before the header. */
  mime() {
    if (!this.header) return '';
    const sound = this.header.filter((x) => x.kind === 'audio').map((x) => (x.codec === 'opus' ? 'opus' : x.codec === 'mp2' ? 'mp4a.6B' : x.codec === 'aac' ? 'mp4a.40.2' : x.codec));
    return `video/mp4; codecs="${[this.encoderCodec, ...sound].join(', ')}"`;
  }

  /** Stopped from outside: the recording was deleted, or the page is going. */
  stop() { this.stopped = true; this.close(); }

  get over() { return this.stopped || this.kept !== null || this.fatal !== null; }

  close() {
    for (const codec of [this.decoder, this.encoder]) if (codec && codec.state !== 'closed') { try { codec.close(); } catch { /* closed by its own error */ } }
    this.decoder = null;
    this.encoder = null;
    for (const frame of this.waiting || []) frame.close();
    this.waiting = null;
    for (const x of this.sound.values()) { x.stereo?.coder?.close(); if (x.stereo) x.stereo.coder = null; }
  }

  /**
   * The stream read again from its beginning with FFmpeg's decoder, where
   * the browser's own do not read its picture. Only before the file's
   * header, while every part of the stream is still on the disk, only
   * once, and only for what that decoder reads. False when
   * that is not to be had.
   */
  again() {
    if (this.s.started || this.soft || !SOFT_CODECS.includes(this.videoCodec) || !softDecoding()) return false;
    this.close();
    this.soft = true;
    this.pass++;
    this.begin();
    return true;
  }

  /** The recording stays as it was sent. Only before the file's header: after it, parts of the stream are gone. */
  keep(reason) {
    if (this.s.started) return;
    this.kept = reason;
    this.close();
  }

  busy() {
    return (this.decoder?.decodeQueueSize || 0) > QUEUE || (this.encoder?.encodeQueueSize || 0) > QUEUE || this.fieldsWaiting > QUEUE || this.piecesWaiting > 1;
  }

  /** Waits for the codecs to work off what they hold. By their own events: a hidden tab's timers run once a second at best. */
  async room() {
    while (!this.over && this.busy()) {
      await new Promise((resolve) => {
        const timer = setTimeout(resolve, 500);
        const done = () => { clearTimeout(timer); resolve(null); };
        this.decoder?.addEventListener('dequeue', done, { once: true });
        this.encoder?.addEventListener('dequeue', done, { once: true });
      });
    }
  }

  /** @param {import('./tsdemux.js').TsUnit} unit */
  unit(unit) {
    const track = this.demux.tracks.find((x) => x.pid === unit.pid);
    if (!track) return;
    if (track.kind === 'video') {
      if (this.videoPid < 0) {
        // The first picture: is there anything here to compress?
        const sounds = this.demux.tracks.filter((x) => x.kind === 'audio');
        // MPEG-2 no browser decodes: FFmpeg's decoder from the first picture, where it can be had.
        if (track.codec === 'mpeg2' && softDecoding() && !this.copy) this.soft = true;
        else if (track.codec !== 'h264' && track.codec !== 'hevc') return this.keep('picture');
        if (sounds.length && !sounds.some((x) => SOUND_CODECS.includes(x.codec))) return this.keep('sound');
        this.videoPid = unit.pid;
        this.videoCodec = track.codec;
      }
      if (unit.pid === this.videoPid) this.picture(unit);
    } else if (SOUND_CODECS.includes(track.codec)) this.frames(unit, track);
  }

  /** @param {import('./tsdemux.js').TsUnit} unit */
  picture(unit) {
    if (unit.dts === null || unit.pts === null) return;
    const info = pictureInfo(unit.data, this.videoCodec, this.seq);
    // A picture sent as two fields, an access unit each: the decoder takes
    // a picture whole, so the second field is joined to the first, by the
    // number the two share. A field left without its pair is dropped.
    if (info.field) {
      const first = this.half;
      this.half = null;
      if (!first || first.info.frame !== info.frame || first.info.field === info.field || unit.gap) {
        this.half = { unit, info };
        return;
      }
      const data = new Uint8Array(first.unit.data.length + unit.data.length);
      data.set(first.unit.data);
      data.set(unit.data, first.unit.data.length);
      return this.whole({ ...first.unit, data }, first.info);
    }
    this.half = null;
    this.whole(unit, info);
  }

  /**
   * @param {import('./tsdemux.js').TsUnit} unit a whole picture
   * @param {ReturnType<typeof pictureInfo>} info
   */
  whole(unit, info) {
    if (unit.dts === null || unit.pts === null) return;
    // A break in the stream (a connection opened again, a packet lost, the
    // 26-hour wrap of its clock): on from the next key picture, the time
    // carried on from where the picture had got to.
    const jumped = this.lastDts >= 0 && Math.abs(unit.dts - this.lastDts) > SECOND;
    // What was gathered for the app before the break is sent as it stands.
    if ((jumped || unit.gap) && this.app) this.sendStretch();
    if (jumped) this.shift = null;
    if (jumped || unit.gap) { this.needKey = true; this.goingOn = false; }
    else if (this.lastDts >= 0 && unit.dts > this.lastDts) this.tick = unit.dts - this.lastDts;
    this.lastDts = unit.dts;

    if (this.needKey) {
      if (!info.key || !info.codec) return;
      // Found later in a recording, another depth is compressed as it
      // comes: the stream before it is no longer there to keep.
      if (!this.s.started) {
        this.depth = info.depth || 8;
        if (!this.copy && !encoderCodec(this.format, 1280, 720, 25, this.depth)) return this.keep('depth');
      }
      // The graphics card's decoder refuses a picture sent as fields.
      if (Boolean(info.interlaced) !== this.interlaced) { this.interlaced = Boolean(info.interlaced); this.decoderCodec = ''; }
      // By the pictures' own times, not the order they are decoded in: a
      // picture shown four later than it is decoded stood before the
      // break, and the key picture after it came out earlier than that.
      // Written already, before the app was closed: on to the key picture after it.
      if ((this.app || this.copy) && this.shift !== null && unit.pts - this.shift <= this.shown) return;
      // As it was sent, a picture is decoded before it is shown, and that
      // is not before the last one of the stream before the break either.
      if (this.shift === null) this.shift = this.copy ? Math.min(unit.pts - this.vNext, unit.dts - this.nextDts) : unit.pts - this.vNext;
      if (!this.app && !this.copy && (!this.decoder || this.decoderCodec !== info.codec)) this.startDecoder(info.codec);
      this.needKey = false;
      this.forceKey = true;
      // Gone on with, what those pictures lean on is in the file already.
      this.entry = this.goingOn ? -Infinity : unit.pts;
      this.goingOn = false;
    } else if (unit.pts < this.entry) {
      // Pictures shown before the one the decoder started from, sent
      // after it: where a broadcast starts a group without an IDR picture
      // they lean on pictures of the group before, which were never
      // decoded. What they would give is left out anyway (encode), and a
      // decoder may give up on them.
      return;
    }
    if (this.shift === null) return;
    this.vNext = Math.max(this.vNext, unit.pts - this.shift + this.tick);
    if (this.app) return void this.lentPicture(unit, info);
    if (this.copy) return void this.asSent(unit, info);
    if (!this.decoder) return;
    try {
      const picture = { type: /** @type {EncodedVideoChunkType} */ (info.key ? 'key' : 'delta'), timestamp: micros(unit.pts - this.shift), data: unit.data };
      if (this.decoder instanceof SoftDecoder) this.decoder.decode(picture); else this.decoder.decode(new EncodedVideoChunk(picture));
    } catch (err) {
      this.decoderLost(err);
    }
  }

  /**
   * A picture laid into the file as it was sent (COPY).
   * @param {import('./tsdemux.js').TsUnit} unit @param {ReturnType<typeof pictureInfo>} info
   */
  asSent(unit, info) {
    if (unit.pts === null || unit.dts === null || this.shift === null) return;
    const units = nalUnits(unit.data);
    if (!this.videoTrack) {
      const priv = this.videoCodec === 'hevc' ? hevcConfig(units, this.depth) : avcConfig(units);
      if (!priv || !info.width || !info.height) { this.needKey = true; return; }
      this.videoTrack = { id: 1, kind: 'video', timescale: SECOND, codec: this.videoCodec === 'hevc' ? 'hevc' : 'avc', priv, width: info.width, height: info.height, colour: null };
      this.steady = true;
    }
    const dts = Math.max(this.nextDts, unit.dts - this.shift);
    this.nextDts = dts + 1;
    this.pictures.push({ data: lengthPrefixed(units), pts: unit.pts - this.shift, dts, key: Boolean(info.key && info.codec), part: this.partNow });
  }

  /**
   * How many of the pictures gathered are written now. As they were sent,
   * those before the last key picture: the file then ends where a
   * compressing gone on with begins. Without a key picture for long they
   * are written all the same, before they fill the memory.
   * @param {boolean} final
   */
  ready(final) {
    const count = this.pictures.length;
    if (final || this.app) return count;
    if (!this.copy) {
      // The last one waits for the next, which says how long it lasts, and
      // what is written ends where nothing still held is shown earlier. The
      // next one shown may not have come yet, though later ones have: the
      // last picture then seemed to last over it, the fragment lay over the
      // beginning of the next, and Firefox threw away the pictures from
      // there to the next key picture. So the next is one picture away, or
      // enough have come after it to know that none is missing.
      const pts = this.pictures.map((p) => p.pts);
      const cuts = wholeCuts(pts);
      const shown = [...pts].sort((a, b) => a - b);
      const step = shown.reduce((least, at, i) => (i && at > shown[i - 1] ? Math.min(least, at - shown[i - 1]) : least), this.tick);
      for (let i = count - 1; i > 0; i--) {
        if (!cuts[i]) continue;
        if (count - i > REORDER_MOST) return i;
        if (Math.min(...pts.slice(i)) - Math.max(...pts.slice(0, i)) < 1.75 * step) return i;
      }
      return count < REORDER_HELD ? 0 : count - 1;
    }
    let key = count - 1;
    while (key > 0 && !this.pictures[key].key) key--;
    return key > 0 || count < COPY_HELD ? key : count - 1;
  }

  /**
   * A picture for the app's encoder: gathered into a piece that runs from
   * a key picture to the first one at least PIECE later, and on past that
   * one to the first picture shown after it (js/appcodec.js says why).
   * @param {import('./tsdemux.js').TsUnit} unit @param {ReturnType<typeof pictureInfo>} info
   */
  lentPicture(unit, info) {
    if (unit.pts === null || unit.dts === null) return;
    if (info.width && info.height) this.sourceSize = { width: info.width, height: info.height };
    const picture = { pts: unit.pts, dts: unit.dts, data: unit.data, key: Boolean(info.key && info.codec), part: this.partNow };
    const run = this.stretch;
    if (!run.length) { if (picture.key) run.push(picture); return; }
    if (this.nextKey < 0 && picture.key && picture.pts - run[0].pts >= PIECE) this.nextKey = run.length;
    run.push(picture);
    if (this.nextKey < 0 || run.length - 1 === this.nextKey || picture.pts <= run[this.nextKey].pts) return;
    const from = this.nextKey;
    this.nextKey = -1;
    this.stretch = run.slice(from);
    this.sendPiece(run.slice(0, run.length - 1), run[from].pts);
  }

  /** What has been gathered sent as a piece that ends where it ends: at a break in the stream, and at its end. */
  sendStretch() {
    const run = this.stretch;
    this.stretch = [];
    this.nextKey = -1;
    if (run.length) this.sendPiece(run, null);
  }

  /**
   * A piece to the app and its pictures into the recording, one piece after another.
   * @param {{ pts: number, dts: number, data: Uint8Array, key: boolean, part: number }[]} pictures @param {number|null} until
   */
  sendPiece(pictures, until) {
    const app = this.app, size = this.sourceSize, shift = this.shift;
    if (!app || !size || shift === null) return;
    const piece = videoPiece(pictures, size, until, this.videoCodec === 'hevc' ? 'hevc' : 'avc', this.depth);
    if (!piece) return;
    const start = pictures[0].pts - shift;
    const fps = Math.min(120, Math.max(1, SECOND / this.tick));
    const bitrate = targetBitrate(this.format, this.quality, size.width, size.height, fps, this.sourceRate);
    const pass = this.pass;
    this.piecesWaiting++;
    this.piecesFrom.push(pictures[0].part);
    this.lending = this.lending.then(async () => {
      if (this.over || pass !== this.pass) return;
      // A device's encoder is one, and may be busy or just let go of (the
      // player's own picture, the app coming back from behind): a piece
      // refused is asked for again, twice, a second apart, before the
      // compressing gives up on it.
      let made = null;
      for (let attempt = 0; made === null; attempt++) {
        try {
          made = madePictures(await askApp(app, piece, { format: this.format, bitrate }));
        } catch (err) {
          if (attempt >= 2 || this.over || pass !== this.pass) throw err;
          console.warn('[iptv] compressing: the device\'s encoder refused a piece, asked again', err);
          await new Promise((resolve) => setTimeout(resolve, 1000));
        }
      }
      if (this.over || pass !== this.pass) return;
      this.videoTrack ||= { id: 1, kind: 'video', timescale: SECOND, codec: made.codec, priv: made.priv, width: made.width, height: made.height, colour: null };
      this.size = [made.width, made.height];
      // What is shown from the next piece's key picture on is that piece's.
      for (const p of made.pictures) if (piece.length === null || p.pts < piece.length) this.pictures.push({ data: p.data, pts: start + p.pts, key: p.key });
      this.steady = true;
      this.piecesFrom.shift();
    }).catch((err) => {
      console.warn('[iptv] compressing: the device\'s encoder failed', err);
      // Before the file is begun the recording stays as it was sent; after, what is left waits for the next try.
      if (this.s.started) { this.fatal ||= err instanceof Error ? err : new Error(String(err)); this.close(); } else this.keep('picture');
    }).finally(() => { this.piecesWaiting--; });
  }

  startDecoder(codec) {
    if (this.decoder && this.decoder.state !== 'closed') this.decoder.close();
    /** @type {VideoDecoder|SoftDecoder} */
    let decoder;
    const init = {
      output: (/** @type {VideoFrame} */ frame) => {
        if (this.decoder !== decoder) return void frame.close();
        if (++this.run >= STEADY) { this.decodeFails = 0; this.steady = true; }
        if (this.interlaced) this.woven(frame); else this.encode(frame);
      },
      error: (/** @type {Error} */ err) => { if (this.decoder === decoder) this.decoderLost(err); },
    };
    try {
      decoder = this.soft && SOFT_CODECS.includes(this.videoCodec) ? new SoftDecoder({ ...init, codec: this.videoCodec }) : new VideoDecoder(init);
    } catch (err) {
      return this.decoderLost(err);
    }
    this.decoder = decoder;
    this.decoderCodec = codec;
    this.run = 0;
   
    try {
      // The graphics card's decoder first; it refuses some streams the
      // browser's own reads (measured: every interlaced one).
      decoder.configure({ codec, hardwareAcceleration: this.interlaced || this.decodeFails >= TRIES / 2 ? 'prefer-software' : 'no-preference' });
    } catch (err) {
      this.decoderLost(err);
    }
  }

  decoderLost(err) {
    console.warn('[iptv] compressing: the decoder failed', err);
    const lost = this.decoder;
    this.decoder = null;
    try { if (lost && lost.state !== 'closed') lost.close(); } catch { /* closed by its own error */ }
    this.needKey = true;
    if (++this.decodeFails < TRIES || this.s.started) return;
    if (!this.again()) this.keep('picture');
  }

  /**
   * A picture of an interlaced stream: looked at for a comb and encoded
   * whole or from one field (unwoven). In order, one after another:
   * reading a picture's lines takes a moment.
   * @param {VideoFrame} frame
   */
  woven(frame) {
    const pass = this.pass;
    this.fieldsWaiting++;
    this.fields = this.fields.then(() => unwoven(frame)).then((picture) => {
      if (pass !== this.pass) return void picture.close();     // of a reading left behind
      this.fieldsWaiting--;
      if (this.over) picture.close(); else this.encode(picture);
    }, (err) => {
      if (pass !== this.pass) return;
      this.fieldsWaiting--;
      console.warn('[iptv] compressing: an interlaced picture was lost', err);
    });
  }

  /** @param {VideoFrame} frame */
  encode(frame) {
    if (this.waiting) return void this.waiting.push(frame);
    // Pictures that are shown before the one the decoder started from come
    // out after it where a broadcast starts a group without an IDR picture
    // (measured after a break: the key picture, then two from before it).
    // They lean on pictures that were never decoded, and are left out.
    if (frame.timestamp <= this.lastUs) return void frame.close();
    this.lastUs = frame.timestamp;
    try {
      const width = frame.displayWidth & ~1, height = frame.displayHeight & ~1;
      if (this.encoder && (this.size[0] !== width || this.size[1] !== height)) {
        this.waiting = [frame];
        return void this.resize();
      }
      if (!this.encoder) this.startEncoder(width, height, frame.colorSpace);
      if (!this.encoder) return void frame.close();
      const keyFrame = this.forceKey || frame.timestamp - this.lastKeyUs >= KEY_EVERY_US;
      if (keyFrame) { this.lastKeyUs = frame.timestamp; this.forceKey = false; }
      this.encoder.encode(frame, { keyFrame });
    } catch (err) {
      this.encoderLost(err);
    }
    frame.close();
  }

  /**
   * The picture changed size: the pictures of the old size are brought
   * out, then an encoder of the new one takes those that came meanwhile.
   */
  async resize() {
    await this.encoder?.flush().catch(() => {});
    if (this.encoder && this.encoder.state !== 'closed') this.encoder.close();
    this.encoder = null;
    this.forceKey = true;
    const frames = this.waiting || [];
    this.waiting = null;
    for (const frame of frames) { if (this.over) frame.close(); else this.encode(frame); }
  }

  startEncoder(width, height, space) {
    const fps = Math.min(120, Math.max(1, SECOND / this.tick));
    const codec = /** @type {string} */ (encoderCodec(this.format, width, height, fps, this.depth));
    const encoder = new VideoEncoder({
      output: (chunk) => { if (this.encoder === encoder) { this.encodeFails = 0; this.encoded(chunk, codec); } },
      error: (err) => { if (this.encoder === encoder) this.encoderLost(err); },
    });
    this.encoder = encoder;
    this.encoderCodec = codec;
   
    this.size = [width, height];
    this.colour ||= colourOf(space);
    encoder.configure({
      codec, width, height, framerate: fps,
      // VP9 and AV1 are encoded by the browser's own software, told to
      // keep pace: measured on a 1080-line channel at 50 pictures a
      // second, Firefox then encodes them at 0.6 times the programme's
      // speed instead of 0.2, with the picture as close to the source,
      // and Chrome is as fast and as good either way. H.264 in Firefox
      // was twice as slow and worse that way, so it and H.265 are not.
      latencyMode: this.play || this.format === 'vp9' || this.format === 'av1' ? 'realtime' : 'quality',
      bitrate: targetBitrate(this.format, this.quality, width, height, fps, this.sourceRate),
      hardwareAcceleration: this.encodeFails >= TRIES / 2 ? 'prefer-software' : 'no-preference',
      // The parameter sets in the stream: see the note at the top.
      ...(this.format === 'h264' ? { avc: { format: 'annexb' } } : {}),
      ...(this.format === 'hevc' ? { hevc: { format: 'annexb' } } : {}),
    });
  }

  encoderLost(err) {
    console.warn('[iptv] compressing: the encoder failed', err);
    const lost = this.encoder;
    this.encoder = null;
    try { if (lost && lost.state !== 'closed') lost.close(); } catch { /* closed by its own error */ }
    this.forceKey = true;
    if (++this.encodeFails < TRIES) return;
    if (this.s.started) { this.fatal = err instanceof Error ? err : new Error(String(err)); this.close(); } else this.keep('encoder');
  }

  /** @param {EncodedVideoChunk} chunk @param {string} codec */
  encoded(chunk, codec) {
    let data = new Uint8Array(chunk.byteLength);
    chunk.copyTo(data);
    const key = chunk.type === 'key';
    const [width, height] = this.size;
    const colour = this.colour;
    if (this.format === 'h264' || this.format === 'hevc') {
      const units = nalUnits(data);
      data = lengthPrefixed(units);
      if (key && !this.videoTrack) {
        const priv = this.format === 'h264' ? avcConfig(units) : hevcConfig(units, this.depth);
        if (priv) this.videoTrack = { id: 1, kind: 'video', timescale: SECOND, codec: this.format === 'h264' ? 'avc' : 'hevc', priv, width, height, colour };
      }
    } else if (key && !this.videoTrack) {
      const level = Number(codec.split('.')[2]);
      const c = colour || [1, 1, 1, 0];
      const priv = this.format === 'vp9'
        ? u8(this.depth > 8 ? 2 : 0, level, (this.depth << 4) | (1 << 1) | c[3], c[0], c[1], c[2], 0, 0)
        : av1Config(data, codec, this.depth);
      this.videoTrack = { id: 1, kind: 'video', timescale: SECOND, codec: this.format, priv, width, height, colour };
    }
    if (!this.videoTrack) return;                            // nothing before the first key picture
    this.pictures.push({ data, pts: ticks(chunk.timestamp), key });
  }

  /**
   * A sound stream's piece: cut into frames, each given its place by
   * counting samples from the first, as the stream's own times are too
   * coarse to chain frames by.
   * @param {import('./tsdemux.js').TsUnit} unit @param {import('./tsdemux.js').TsTrack} track
   */
  frames(unit, track) {
    let s = this.sound.get(unit.pid);
    // Played, a stream has one sound track: the first the browser plays as it is, or that a stereo one can be made of.
    if (!s && this.play && (this.sound.size || !(this.play.sound(track.codec) || STEREO[track.codec]))) return;
    if (!s) {
      const saved = this.s.tracks.find((x) => x.pid === unit.pid);
      // A track that turns up after the header was written has no place in it.
      if (this.s.started && !saved) return;
      s = { id: saved?.id || 0, pid: unit.pid, codec: track.codec, language: track.language, split: new FrameSplitter(track.codec), head: null, next: saved?.next ?? null, samples: [], stereo: null };
      this.sound.set(unit.pid, s);
      // The same sound for a browser, where this is one it cannot play:
      // in a file being gone on with, only if the file has the track.
      const kind = STEREO[track.codec];
      if (kind && (!this.s.started || saved?.stereo)) {
        const stereo = s.stereo = { id: saved?.stereo || 0, coder: /** @type {AudioTranscoder|null} */ (null), work: Promise.resolve(), samples: /** @type {object[]} */ ([]) };
        stereo.work = AudioTranscoder.open(kind, (err) => console.warn('[iptv] compressing: the stereo sound failed', err))
          .then((coder) => { if (this.over) coder.close(); else stereo.coder = coder; }, (err) => console.warn('[iptv] compressing: no stereo sound beside the track', err));
      }
    }
    if (this.shift === null || unit.gap) { s.split.reset(); if (this.shift === null) return; }
    // Where the stream says this piece's first frame belongs; the count is
    // kept unless it has come apart from that by a fifth of a second.
    let place = unit.pts !== null && s.split.rest.length === 0 ? unit.pts - this.shift : null;
    for (const { data, head } of s.split.push(unit.data)) {
      s.head ||= head;
      if (head.rate !== s.head.rate) continue;
      if (place !== null) {
        const at = Math.round(place * head.rate / SECOND);
        place += head.samples * SECOND / head.rate;
        // Ahead of the count: a hole, and the count jumps over it. Behind
        // it: sound from before what is written already (a break in the
        // stream is seen in the picture a moment after its sound has
        // begun), which is left out, never laid over.
        if (s.next === null || at - s.next > head.rate / 5) s.next = at;
        // (By half a frame: a compressing gone on with reads again what it
        // had read, and a fifth of a second of it was laid in twice.)
        else if (s.next - at > head.samples / 2) continue;
      }
      if (s.next === null) continue;
      if (s.next >= 0) {
        s.samples.push({ data, dts: s.next, duration: head.samples });
        // One after another: the decoder and the encoder each take a moment.
        const stereo = s.stereo, pts = s.next / head.rate * 1e9;
        if (stereo) stereo.work = stereo.work.then(() => stereo.coder?.push({ pts, data })).catch(() => {});
      }
      s.next += head.samples;
    }
  }

  /**
   * What has come out of the encoder so far written as a part, the state
   * kept, and the parts of the stream it came from deleted.
   * @param {number} next the first part of the stream not read yet
   * @param {boolean} final
   */
  async commit(next, final) {
    /** @type {Uint8Array[]} */
    const chunks = [];
    // The stereo sound made so far: what has been given to its encoder is
    // waited for, and at the end what the encoder still holds.
    for (const x of this.sound.values()) {
      const stereo = x.stereo;
      if (!stereo) continue;
      await stereo.work;
      if (final) await stereo.coder?.finish().catch(() => {});
      if (stereo.coder) stereo.samples.push(...stereo.coder.take());
      else if (!this.s.started) x.stereo = null;             // it could not be opened: no such track
    }
    // (The app's pieces come whole, each ending before a key picture: its last picture lasts as one does.)
    const take = this.ready(final);
    // The file is begun, and the stream deleted behind it, only once the
    // decoder has shown that it reads this picture (STEADY).
    if (take > 0 && !this.s.started && (this.steady || final)) {
      const sounds = [...this.sound.values()].filter((x) => x.head);
      for (const [pid, x] of this.sound) if (!x.head) this.sound.delete(pid);
      let id = 1;
      const tracks = [this.videoTrack];
      for (const x of sounds) {
        // Played, the sound the browser cannot decode is left out: its stereo copy is the track.
        const own = !(this.play && !this.play.sound(x.codec));
        x.id = own ? ++id : 0;
        if (own) tracks.push({ id: x.id, kind: 'audio', timescale: x.head.rate, codec: x.codec, priv: x.head.priv, channels: x.head.channels, rate: x.head.rate, language: x.language });
        if (!x.stereo?.coder) continue;
        x.stereo.id = ++id;
        tracks.push({ id: x.stereo.id, kind: 'audio', timescale: STEREO_RATE, codec: x.stereo.coder.codec, priv: x.stereo.coder.description, channels: 2, rate: STEREO_RATE, language: x.language });
      }
      chunks.push(initSegment(tracks));
      this.header = tracks;
      this.s.started = true;
    }
    if (this.s.started) {
      // Each track's samples with their time in seconds, then laid into
      // the file a second at a time, the picture and the sound of that
      // second in one fragment.
      /** @type {{ trackId: number, at: number, sample: object }[]} */
      const all = [];
      if (take > 0) {
        // An encoder here gives its pictures in the order they are shown,
        // or nearly: when each is decoded is worked out. As it was sent, the stream says it.
        const { dts, cts } = this.copy
          ? { dts: this.pictures.map((p) => p.dts || 0), cts: this.pictures.map((p) => p.pts - (p.dts || 0)) }
          : decodeTimes(this.pictures.map((p) => p.pts));
        const lasts = durations(dts, this.tick);
        // The very last picture lasts as long as one does, not as long as
        // the one before it happened to (seconds, after a hole).
        if (final || this.app) lasts[lasts.length - 1] = this.tick;
        this.shown = Math.max(this.shown, ...this.pictures.slice(0, take).map((p) => p.pts));
        // A second's fragment begins where the pictures may be cut.
        const cuts = this.copy ? null : wholeCuts(this.pictures.map((p) => p.pts));
        let at = 0;
        this.pictures.slice(0, take).forEach((p, i) => all.push({ trackId: 1, at: at = !cuts || cuts[i] ? dts[i] / SECOND : at, sample: { data: p.data, dts: dts[i], cts: cts[i], duration: lasts[i], keyframe: p.key } }));
        this.pictures = this.pictures.slice(take);
      }
      // The sound of a picture still held is held with it: laid seconds
      // ahead of its picture, it is not heard by a player that reads the
      // file from front to back.
      const until = this.copy && !final ? (this.pictures[0]?.dts ?? Infinity) / SECOND : Infinity;
      const due = (/** @type {any[]} */ samples, /** @type {number} */ trackId, /** @type {number} */ rate) => {
        const from = samples.findIndex((f) => f.dts / rate >= until);
        const now = from < 0 ? samples : samples.slice(0, from);
        for (const f of now) all.push({ trackId, at: f.dts / rate, sample: { ...f, cts: 0, keyframe: true } });
        return from < 0 ? [] : samples.slice(from);
      };
      for (const x of this.sound.values()) {
        x.samples = x.id && x.head ? due(x.samples, x.id, x.head.rate) : [];
        if (x.stereo?.id) x.stereo.samples = due(x.stereo.samples, x.stereo.id, STEREO_RATE);
      }
      /** @type {Map<number, Map<number, object[]>>} second → track → samples */
      const seconds = new Map();
      for (const { trackId, at, sample } of all) {
        const second = Math.floor(at);
        if (!seconds.has(second)) seconds.set(second, new Map());
        const tracks = /** @type {Map<number, object[]>} */ (seconds.get(second));
        if (!tracks.has(trackId)) tracks.set(trackId, []);
        /** @type {object[]} */ (tracks.get(trackId)).push(sample);
      }
      for (const second of [...seconds.keys()].sort((a, b) => a - b)) {
        let runs = [];
        for (const [trackId, samples] of /** @type {Map<number, any[]>} */ (seconds.get(second))) {
          // A hole in the sound starts a run of its own, which says its
          // time; a track has one run in a fragment.
          let from = 0;
          for (let i = 1; i <= samples.length; i++) {
            if (trackId !== 1 && i < samples.length && samples[i].dts === samples[i - 1].dts + samples[i - 1].duration) continue;
            if (trackId === 1 && i < samples.length) continue;
            if (runs.some((r) => r.trackId === trackId)) { chunks.push(fragment(++this.s.seq, runs)); runs = []; }
            runs.push({ trackId, samples: samples.slice(from, i) });
            from = i;
          }
        }
        if (runs.length) chunks.push(fragment(++this.s.seq, runs));
      }
    }
    if (chunks.length) {
      await this.io.write(this.s.parts, chunks);
      this.s.parts++;
      for (const c of chunks) this.s.bytes += c.length;
    }
    if (this.s.started) {
      // With the app's encoder a part is done with only when the pictures
      // that came in it are written: what is at the app, or still being
      // gathered for it, would be lost with the app.
      // As it was sent, likewise the key picture the file goes on from. It
      // is known whole only where the next one begins, and the stream's
      // table stands before it: two parts back has both.
      const waits = final ? next : this.app ? Math.min(next, this.piecesFrom[0] ?? Infinity, this.stretch[0]?.part ?? Infinity)
        : this.copy ? Math.min(next, (this.pictures[0]?.part ?? Infinity) - 2) : next;
      this.s.next = Math.max(this.s.next, waits);
      this.s.raw = this.raw;
      for (const [index, size] of this.sizes) if (index >= this.s.next) this.s.raw -= size;
      this.s.end = this.vNext;
      if (this.app || this.copy) { this.s.shift = this.shift; this.s.shown = this.shown; }
      this.s.done = final;
      // A track not heard since the tab was opened again keeps its place.
      this.s.tracks = [
        ...this.s.tracks.filter((x) => !this.sound.has(x.pid)),
        ...[...this.sound.values()].map((x) => ({ id: x.id, pid: x.pid, kind: 'audio', next: x.samples[0]?.dts ?? x.next, rate: x.head?.rate || 0, ...(x.stereo?.id ? { stereo: x.stereo.id } : {}) })),
      ];
    }
    await this.onProgress(this.s);
    if (this.s.started) {
      const gone = this.held.filter((index) => index < this.s.next);
      this.held = this.held.filter((index) => index >= this.s.next);
      for (const index of gone) { await this.io.remove(index).catch(() => {}); this.sizes.delete(index); }
    }
  }
}
