// @ts-check
// What a stream is made of, in the words a viewer knows it by: its codecs,
// its size and its pictures a second. For the statistics over the picture
// (js/nextepisode.js) and for the name of a recording saved as a file.
//
// A recording's facts are read from the file itself, when it is saved: a
// channel's playlist claims what it likes, a compressed recording is no
// longer what was sent, and one made before this was thought of has its
// name right all the same.

import { TsDemuxer, pictureInfo, FrameSplitter, SOUND_CODECS } from './tsdemux.js';
import { children, describeEntry } from './mp4file.js';

/**
 * @typedef {{ video?: string, audio?: string, width?: number, height?: number, fps?: number, interlaced?: boolean }} Facts
 */

// By how each begins, as MediaSource, an MP4 file, Matroska, Android and the
// transport stream's reader (js/tsdemux.js) write them.
/** @type {[RegExp, string][]} */
const CODECS = [
  [/^(avc|h264|video\/avc|v_mpeg4\/iso\/avc)/i, 'H.264'],
  [/^(hvc1|hev1|hevc|h265|dvh|video\/hevc|v_mpegh\/iso\/hevc)/i, 'H.265'],
  [/^(vp0?9|video\/x-vnd\.on2\.vp9|v_vp9)/i, 'VP9'],
  [/^(av01|av1|video\/av01|v_av1)/i, 'AV1'],
  [/^(mpeg2|video\/mpeg2|v_mpeg2)/i, 'MPEG-2'],
  [/^(mp4a\.(6b|69|40\.33)|mp2$|audio\/mpeg-l2|a_mpeg\/l2)/i, 'MP2'],
  [/^(mp4a\.40\.34|mp3|\.mp3|audio\/mpeg$|a_mpeg\/l3)/i, 'MP3'],
  [/^(mp4a|aac|latm|audio\/mp4a|a_aac)/i, 'AAC'],
  [/^(ec-3|eac3|audio\/eac3|a_eac3)/i, 'E-AC-3'],
  [/^(ac-3|ac3|audio\/ac3|a_ac3)/i, 'AC-3'],
  [/^(opus|audio\/opus|a_opus)/i, 'Opus'],
  [/^(flac|audio\/flac|a_flac)/i, 'FLAC'],
  [/^(dts|audio\/vnd\.dts|a_dts)/i, 'DTS'],
];

/** A codec's everyday name; '' for one not known, which is then not named at all. */
export const codecLabel = (/** @type {string|null|undefined} */ codec) => CODECS.find(([form]) => form.test(codec || ''))?.[1] || '';

/** Pictures a second to two decimals at most: 25, 50, 23.98. */
const rounded = (/** @type {number} */ fps) => (Math.abs(fps - Math.round(fps)) < 0.015 ? Math.round(fps) : Math.round(fps * 100) / 100);

// As much of a recording as its facts are looked for in: ten seconds of a
// 4K channel, and far more than one picture group of any other.
const HEAD_BYTES = 24 * 1024 * 1024;
const PICTURES = 100;

/** @param {Uint8Array} bytes @returns {Facts} */
export function tsFacts(bytes) {
  /** @type {Facts} */
  const facts = {};
  const demux = new TsDemuxer();
  const seq = {};
  /** @type {number[]} */
  const times = [];
  let fields = false, pid = -1, last = -1;
  const STEP = 1024 * 1024;
  for (let at = 0; at < bytes.length && !(times.length >= PICTURES && facts.audio); at += STEP) {
    for (const unit of demux.push(bytes.subarray(at, at + STEP))) {
      const track = demux.tracks.find((x) => x.pid === unit.pid);
      if (!track) continue;
      if (track.kind === 'audio') {
        // The table names what may never be sent: the first one heard.
        if (!facts.audio && SOUND_CODECS.includes(track.codec) && new FrameSplitter(track.codec).push(unit.data).length) facts.audio = track.codec;
        continue;
      }
      if (pid < 0) pid = unit.pid;
      if (unit.pid !== pid || unit.pts === null || unit.dts === null) continue;
      const info = pictureInfo(unit.data, track.codec, seq);
      facts.video = track.codec;
      if (info.field) fields = true;
      if (info.width && info.height && !facts.width) Object.assign(facts, { width: info.width, height: info.height, interlaced: Boolean(info.interlaced) });
      // A break in the stream: counted anew from there.
      if (unit.gap || (last >= 0 && Math.abs(unit.dts - last) > 90000)) times.length = 0;
      last = unit.dts;
      if (times.length < PICTURES) times.push(unit.dts);
    }
  }
  if (times.length > 5) {
    const each = (times[times.length - 1] - times[0]) / (times.length - 1);
    // Fields come one by one, two to a picture.
    if (each > 0) facts.fps = rounded(90000 / each / (fields ? 2 : 1));
  }
  return facts;
}

/** @param {Uint8Array} bytes the beginning of an MP4 in fragments, as a recording is @returns {Facts} */
export function mp4Facts(bytes) {
  /** @type {Facts} */
  const facts = {};
  const view = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
  const within = (box, type) => children(bytes, box.body, box.end).find((c) => c.type === type);
  let id = -1, scale = 0, usual = 0, count = 0, span = 0;
  for (const box of children(bytes, 0, bytes.length)) {
    if (box.type === 'moov' && id < 0) {
      for (const trak of children(bytes, box.body, box.end).filter((c) => c.type === 'trak')) {
        const tkhd = within(trak, 'tkhd'), mdia = within(trak, 'mdia');
        const mdhd = mdia && within(mdia, 'mdhd'), hdlr = mdia && within(mdia, 'hdlr'), minf = mdia && within(mdia, 'minf');
        const stbl = minf && within(minf, 'stbl'), stsd = stbl && within(stbl, 'stsd');
        if (!tkhd || !mdhd || !hdlr || !stsd) continue;
        const kind = String.fromCharCode(...bytes.subarray(hdlr.body + 8, hdlr.body + 12));
        const entry = bytes.subarray(stsd.body + 8, stsd.end);
        if (kind === 'soun' && !facts.audio) { const e = describeEntry(entry, 'audio'); facts.audio = e.codec || e.format; }
        if (kind !== 'vide' || id >= 0) continue;
        const e = describeEntry(entry, 'video');
        Object.assign(facts, { video: e.codec || e.format, width: e.width, height: e.height });
        // The entry does not say whether the picture is interlaced, the
        // H.264 stream's own parameters in it do.
        const avcC = children(entry, 86, entry.length).find((c) => c.type === 'avcC');
        if (avcC) facts.interlaced = Boolean(pictureInfo(new Uint8Array([0, 0, 0, 1, ...entry.subarray(avcC.body + 8, avcC.end)]), 'h264').interlaced);
        id = view.getUint32(tkhd.body + (bytes[tkhd.body] === 1 ? 20 : 12));
        scale = view.getUint32(mdhd.body + (bytes[mdhd.body] === 1 ? 20 : 12));
      }
      const mvex = within(box, 'mvex');
      for (const trex of mvex ? children(bytes, mvex.body, mvex.end) : []) if (trex.type === 'trex' && view.getUint32(trex.body + 4) === id) usual = view.getUint32(trex.body + 12);
    }
    // How long the pictures of the first fragments last.
    if (box.type !== 'moof' || id < 0 || count >= PICTURES) continue;
    for (const traf of children(bytes, box.body, box.end).filter((c) => c.type === 'traf')) {
      const tfhd = within(traf, 'tfhd');
      if (!tfhd || view.getUint32(tfhd.body + 4) !== id) continue;
      const has = view.getUint32(tfhd.body);
      const at = tfhd.body + 8 + (has & 1 ? 8 : 0) + (has & 2 ? 4 : 0);
      const each = has & 8 ? view.getUint32(at) : usual;
      for (const trun of children(bytes, traf.body, traf.end).filter((c) => c.type === 'trun')) {
        const flags = view.getUint32(trun.body), n = view.getUint32(trun.body + 4);
        const first = trun.body + 8 + (flags & 1 ? 4 : 0) + (flags & 4 ? 4 : 0);
        const size = 4 * [0x100, 0x200, 0x400, 0x800].filter((f) => flags & f).length;
        for (let i = 0; i < n; i++) {
          const lasts = flags & 0x100 ? (first + i * size + 4 <= trun.end ? view.getUint32(first + i * size) : 0) : each;
          // A picture that stands over a hole says nothing of the others.
          if (lasts > 0 && lasts < scale / 2) { count++; span += lasts; }
        }
      }
    }
  }
  if (count > 5 && scale) facts.fps = rounded(count * scale / span);
  return facts;
}

/**
 * What a recording is made of, from its beginning.
 * @param {Blob} blob @param {string} ext
 * @param {boolean} [made] an MP4 the player made itself (js/compress.js)
 * @returns {Promise<Facts>}
 */
export async function recordingFacts(blob, ext, made = false) {
  const bytes = new Uint8Array(await blob.slice(0, HEAD_BYTES).arrayBuffer());
  if (ext !== 'mp4') return tsFacts(bytes);
  const facts = mp4Facts(bytes);
  // An MP4 has one name for both layers of MPEG audio, and what is laid
  // into one here is always the second.
  if (made && codecLabel(facts.audio) === 'MP3') facts.audio = 'mp2';
  return facts;
}

/**
 * The pieces of a file's name the settings ask for, in the way such names
 * are written: "H264 AAC", "1080p50", or "50fps" alone. '' with none asked for.
 * @param {Facts} facts
 * @param {{ recNameCodecs?: boolean, recNameSize?: boolean, recNameFps?: boolean }} asked
 */
export function nameTags(facts, { recNameCodecs = false, recNameSize = false, recNameFps = false }) {
  const plain = (/** @type {string|undefined} */ codec) => codecLabel(codec).replace(/[.-]/g, '');
  const size = recNameSize && facts.height ? `${facts.height}${facts.interlaced ? 'i' : 'p'}` : '';
  const fps = recNameFps && facts.fps ? facts.fps : '';
  return [
    ...(recNameCodecs ? [plain(facts.video), plain(facts.audio)] : []),
    // Together they read as the picture's sizes do under the picture.
    size || !fps ? `${size}${fps}` : `${fps}fps`,
  ].filter(Boolean).join(' ');
}

/** A codec's name to one the browser can be asked of, where a file names it in its own way (V_MPEG4/ISO/AVC). */
const ASKED = /** @type {Record<string, string>} */ ({ 'H.264': 'avc1.640028', 'H.265': 'hvc1.1.6.L150.90', VP9: 'vp09.00.40.08', AV1: 'av01.0.08M.08' });

/** @type {Map<string, 'hardware'|'software'|undefined>} */
const decoders = new Map();

/**
 * Whether the browser decodes such a picture in the hardware or on the
 * processor, for the statistics. No browser says which decoder is at work;
 * what it says is whether decoding this would be power efficient, and in
 * Chrome that was so exactly when its media log named the hardware's
 * decoder, but for a picture of 180 lines, which Chrome gives to the
 * processor whatever it claims. Of one that small nothing is said. The
 * answer comes later, so the first asking of a codec and a size gives
 * undefined, as does a browser that does not know.
 * @param {string|undefined} codec @param {number} width @param {number} height @param {number} [fps]
 * @returns {'hardware'|'software'|undefined}
 */
export function decoderOf(codec, width, height, fps) {
  const asked = codec && /^(avc|hvc|hev|vp09|av01)[^.]*\./.test(codec) ? codec : ASKED[codecLabel(codec)];
  const { mediaCapabilities } = navigator;
  if (!asked || !(height >= 360) || !mediaCapabilities?.decodingInfo) return undefined;
  const key = `${asked} ${width}x${height}`;
  if (!decoders.has(key)) {
    decoders.set(key, undefined);
    mediaCapabilities.decodingInfo({ type: 'media-source', video: { contentType: `video/mp4; codecs="${asked}"`, width, height, bitrate: 8_000_000, framerate: fps || 25 } })
      .then((said) => { if (said.supported) decoders.set(key, said.powerEfficient ? 'hardware' : 'software'); }, () => {});
  }
  return decoders.get(key);
}
