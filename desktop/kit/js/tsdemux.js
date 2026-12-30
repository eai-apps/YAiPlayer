// @ts-check
// MPEG-TS taken apart, for compressing a recording (js/compress.js).
//
// The player never needed this: mpegts.js plays a transport stream, and a
// recording is the stream as it came. Compressing one means decoding its
// picture, and the decoder wants what the stream carries one picture at a
// time, so here the packets are sorted by stream and put back together
// into the pieces they were cut from (PES), each with its time.
//
// Only what the compressing needs is read: the programme's table (which
// streams there are, of what kind and in which language), the picture's
// access units, and the sound's frames with what an MP4 has to say of
// them. Subtitles sent as pictures and teletext are left where they are.

const PACKET = 188;
const SYNC = 0x47;

/**
 * @typedef {{ pid: number, kind: 'video'|'audio', codec: string, language: string }} TsTrack
 * @typedef {{ pid: number, pts: number|null, dts: number|null, data: Uint8Array, gap: boolean }} TsUnit
 */

// What a stream of the programme's table is: its kind and codec by the
// type, or for a private stream (6) by its descriptor, as DVB sends AC-3.
const TYPES = {
  0x01: ['video', 'mpeg2'], 0x02: ['video', 'mpeg2'], 0x1b: ['video', 'h264'], 0x24: ['video', 'hevc'],
  0x03: ['audio', 'mp2'], 0x04: ['audio', 'mp2'], 0x0f: ['audio', 'aac'], 0x11: ['audio', 'latm'],
  0x81: ['audio', 'ac3'], 0x87: ['audio', 'eac3'],
};
const PRIVATE = { 0x6a: ['audio', 'ac3'], 0x7a: ['audio', 'eac3'] };

function concat(parts, size) {
  if (parts.length === 1) return parts[0];
  const out = new Uint8Array(size);
  let at = 0;
  for (const part of parts) { out.set(part, at); at += part.length; }
  return out;
}

/** A PES header's 33-bit time at o, in 90 kHz ticks. */
const stamp = (b, o) => (b[o] & 0x0e) * 536870912 + (((b[o + 1] << 22) | ((b[o + 2] & 0xfe) << 14) | (b[o + 3] << 7) | (b[o + 4] >> 1)) >>> 0);

export class TsDemuxer {
  constructor() {
    this.carry = new Uint8Array(0);
    this.pmtPid = -1;
    /** @type {TsTrack[]} the programme's picture and sound, once its table has come */
    this.tracks = [];
    /** @type {Map<number, { parts: Uint8Array[], size: number, cc: number, gap: boolean, open: boolean }>} */
    this.streams = new Map();
    /** @type {{ parts: Uint8Array[], size: number, want: number }|null} the table's section being gathered */
    this.section = null;
  }

  /**
   * More of the stream, cut anywhere. Returns the pieces these bytes
   * completed, in the stream's order.
   * @param {Uint8Array} bytes
   * @returns {TsUnit[]}
   */
  push(bytes) {
    let data = bytes;
    if (this.carry.length) {
      data = new Uint8Array(this.carry.length + bytes.length);
      data.set(this.carry);
      data.set(bytes, this.carry.length);
    }
    /** @type {TsUnit[]} */
    const out = [];
    let at = 0;
    while (at + PACKET <= data.length) {
      // Out of step: on to the next byte that is followed by another
      // packet's first, a packet's length on.
      if (data[at] !== SYNC || (at + PACKET < data.length && data[at + PACKET] !== SYNC)) { at++; continue; }
      this.packet(data, at, out);
      at += PACKET;
    }
    this.carry = data.slice(at);
    return out;
  }

  /** The pieces still open at the stream's end. */
  flush() {
    /** @type {TsUnit[]} */
    const out = [];
    for (const [pid, s] of this.streams) this.close(pid, s, out);
    return out;
  }

  /** After a break in the stream: nothing half gathered is carried over it. */
  reset() {
    this.carry = new Uint8Array(0);
    this.section = null;
    for (const s of this.streams.values()) { s.parts = []; s.size = 0; s.open = false; s.cc = -1; s.gap = true; }
  }

  packet(data, at, out) {
    if (data[at + 1] & 0x80) return;                         // the sender marked it broken
    const start = (data[at + 1] & 0x40) !== 0;
    const pid = ((data[at + 1] & 0x1f) << 8) | data[at + 2];
    const field = (data[at + 3] >> 4) & 3;
    if (!(field & 1)) return;
    let from = at + 4;
    if (field & 2) from += 1 + data[from];
    if (from >= at + PACKET) return;
    const payload = data.subarray(from, at + PACKET);

    if (pid === 0) { if (start) this.pat(payload.subarray(1 + payload[0])); return; }
    if (pid === this.pmtPid) { this.table(payload, start); return; }
    const s = this.streams.get(pid);
    if (!s) return;
    // A packet lost on the way: what was being gathered has a hole in it
    // and is dropped, and the next piece says that something is missing.
    const cc = data[at + 3] & 0x0f;
    if (cc === s.cc && !start) return;                       // a packet sent twice
    // The last packet of a piece may be the one lost, with the next piece
    // starting whole: the cut one is dropped all the same.
    if (s.cc >= 0 && cc !== ((s.cc + 1) & 0x0f)) { s.parts = []; s.size = 0; s.open = false; s.gap = true; }
    s.cc = cc;
    if (start) { this.close(pid, s, out); s.open = true; }
    if (s.open) { s.parts.push(payload); s.size += payload.length; }
  }

  close(pid, s, out) {
    if (!s.open || !s.size) return;
    const b = concat(s.parts, s.size);
    s.parts = []; s.size = 0; s.open = false;
    if (b.length < 9 || b[0] !== 0 || b[1] !== 0 || b[2] !== 1) return;
    const flags = b[7];
    const pts = flags & 0x80 ? stamp(b, 9) : null;
    const dts = (flags & 0xc0) === 0xc0 ? stamp(b, 14) : pts;
    out.push({ pid, pts, dts, data: b.subarray(9 + b[8]), gap: s.gap });
    s.gap = false;
  }

  pat(s) {
    // The first programme that is not the network's own table.
    const end = 3 + (((s[1] & 0x0f) << 8) | s[2]) - 4;
    for (let i = 8; i + 4 <= end; i += 4) {
      if ((s[i] << 8) | s[i + 1]) { this.pmtPid = ((s[i + 2] & 0x1f) << 8) | s[i + 3]; return; }
    }
  }

  /** The programme's table may be longer than a packet: gathered whole first. */
  table(payload, start) {
    if (start) {
      const s = payload.subarray(1 + payload[0]);
      if (s.length < 3) return;
      this.section = { parts: [s], size: s.length, want: 3 + (((s[1] & 0x0f) << 8) | s[2]) };
    } else if (this.section) {
      this.section.parts.push(payload);
      this.section.size += payload.length;
    }
    if (!this.section || this.section.size < this.section.want) return;
    const s = concat(this.section.parts, this.section.size);
    this.section = null;
    if (s[0] !== 2) return;
    const end = 3 + (((s[1] & 0x0f) << 8) | s[2]) - 4;
    /** @type {TsTrack[]} */
    const tracks = [];
    let i = 12 + (((s[10] & 0x0f) << 8) | s[11]);
    while (i + 5 <= end) {
      const type = s[i];
      const pid = ((s[i + 1] & 0x1f) << 8) | s[i + 2];
      const infoEnd = i + 5 + (((s[i + 3] & 0x0f) << 8) | s[i + 4]);
      let what = TYPES[type] || null;
      let language = '';
      for (let d = i + 5; d + 2 <= infoEnd; d += 2 + s[d + 1]) {
        if (s[d] === 0x0a && s[d + 1] >= 3) language = String.fromCharCode(s[d + 2], s[d + 3], s[d + 4]).toLowerCase();
        if (type === 0x06 && PRIVATE[s[d]]) what = PRIVATE[s[d]];
      }
      if (what) {
        tracks.push({ pid, kind: /** @type {'video'|'audio'} */ (what[0]), codec: what[1], language: /^[a-z]{3}$/.test(language) ? language : '' });
        if (!this.streams.has(pid)) this.streams.set(pid, { parts: [], size: 0, cc: -1, gap: false, open: false });
      }
      i = infoEnd;
    }
    this.tracks = tracks;
  }
}

/* ------------------------------------------------------------ the picture */

/** The NAL units of an Annex B access unit, without their start codes. */
export function nalUnits(data) {
  const out = [];
  let from = -1;
  const n = data.length;
  for (let i = 0; i + 2 < n; i++) {
    if (data[i + 2] > 1) { i += 2; continue; }               // no start code can end here
    if (data[i] !== 0 || data[i + 1] !== 0 || data[i + 2] !== 1) continue;
    if (from >= 0) { let end = i; while (end > from && data[end - 1] === 0) end--; out.push(data.subarray(from, end)); }
    from = i + 3;
    i += 2;
  }
  if (from >= 0 && from < n) out.push(data.subarray(from));
  return out;
}

/** The units as an MP4 sample holds them: each behind its length. */
export function lengthPrefixed(units) {
  let size = 0;
  for (const u of units) size += 4 + u.length;
  const out = new Uint8Array(size);
  const view = new DataView(out.buffer);
  let at = 0;
  for (const u of units) { view.setUint32(at, u.length); out.set(u, at + 4); at += 4 + u.length; }
  return out;
}

/** A NAL unit's payload without the bytes that keep start codes out of it. */
function rbsp(nal, limit = 64) {
  const out = [];
  for (let i = 0; i < nal.length && out.length < limit; i++) {
    if (i >= 2 && nal[i] === 3 && nal[i - 1] === 0 && nal[i - 2] === 0) continue;
    out.push(nal[i]);
  }
  return out;
}

function bitReader(bytes) {
  let at = 0;
  const bit = () => { const b = (bytes[at >> 3] >> (7 - (at & 7))) & 1; at++; return b || 0; };
  const bits = (n) => { let v = 0; for (let i = 0; i < n; i++) v = v * 2 + bit(); return v; };
  const ue = () => { let zeros = 0; while (!bit() && zeros < 32) zeros++; return 2 ** zeros - 1 + bits(zeros); };
  const se = () => { const v = ue(); return v & 1 ? (v + 1) / 2 : -v / 2; };
  return { bit, bits, ue, se };
}

/**
 * What a picture's access unit says of itself: whether a decoder can start
 * from it, and at a sequence's start the codec string, the sample depth and
 * whether the picture is sent as fields (interlaced). An interlaced H.264
 * picture may come as its two fields apart, an access unit each, as every
 * real interlaced channel measured sends it: `field` then says which this
 * one is (1 the top, 2 the bottom) and `frame` the number the two share.
 * That is read from the slice with what the sequence's parameters said,
 * which `seq` carries from one unit to the next.
 * @param {Uint8Array} data @param {string} codec 'h264', 'hevc' or 'mpeg2'
 * @param {{ bits?: number, planes?: boolean, fields?: boolean }} [seq]
 * @returns {{ key: boolean, codec?: string, depth?: number, interlaced?: boolean, field?: number, frame?: number, width?: number, height?: number }}
 */
export function pictureInfo(data, codec, seq = {}) {
  const info = /** @type {{ key: boolean, codec?: string, depth?: number, interlaced?: boolean, field?: number, frame?: number, width?: number, height?: number }} */ ({ key: false });
  if (codec === 'mpeg2') {
    // A sequence header (start code B3) is where a decoder can start. The
    // picture may be interlaced or not, which is told from the picture
    // itself when it has been decoded (js/compress.js).
    for (let i = 0; i + 3 < data.length; i++) {
      if (data[i] === 0 && data[i + 1] === 0 && data[i + 2] === 1 && data[i + 3] === 0xb3) return { key: true, codec: 'mpeg2', depth: 8, interlaced: true };
    }
    return info;
  }
  for (const nal of nalUnits(data)) {
    if (codec === 'hevc') {
      const type = (nal[0] >> 1) & 0x3f;
      if (type >= 16 && type <= 23) info.key = true;
      if (type === 33 && !info.codec) {
        // The profile, tier and level stand at fixed places of the
        // sequence's parameters.
        const b = rbsp(nal, 16);
        const profile = b[3] & 0x1f;
        let compat = 0;
        for (let i = 0; i < 32; i++) if ((b[4 + (i >> 3)] >> (7 - (i & 7))) & 1) compat += 2 ** i;
        info.codec = `hvc1.${['', 'A', 'B', 'C'][b[3] >> 6]}${profile}.${compat.toString(16).toUpperCase()}.${b[3] & 0x20 ? 'H' : 'L'}${b[14]}.B0`;
        info.depth = profile === 2 ? 10 : 8;
        info.interlaced = false;
        // The picture's size, past the profile and level of each layer,
        // less what the stream says to cut off its edges.
        const r = bitReader(rbsp(nal.subarray(2), 96));
        r.bits(4);
        const layers = r.bits(3);
        r.bit();
        for (let i = 0; i < 12; i++) r.bits(8);
        if (layers) {
          const present = [];
          for (let i = 0; i < layers; i++) present.push([r.bit(), r.bit()]);
          for (let i = layers; i < 8; i++) r.bits(2);
          for (const [profiled, levelled] of present) {
            if (profiled) for (let i = 0; i < 11; i++) r.bits(8);
            if (levelled) r.bits(8);
          }
        }
        r.ue();
        const chroma = r.ue();
        if (chroma === 3) r.bit();
        const across = r.ue(), down = r.ue();
        const cut = r.bit() ? [r.ue(), r.ue(), r.ue(), r.ue()] : [0, 0, 0, 0];
        info.width = across - (cut[0] + cut[1]) * (chroma === 1 || chroma === 2 ? 2 : 1);
        info.height = down - (cut[2] + cut[3]) * (chroma === 1 ? 2 : 1);
      }
    } else {
      const type = nal[0] & 0x1f;
      if (type === 5) info.key = true;
      if ((type === 1 || type === 5) && info.field === undefined && seq.bits) {
        const r = bitReader(rbsp(nal.subarray(1), 24));
        r.ue(); r.ue(); r.ue();                              // first macroblock, slice type, parameter set
        if (seq.planes) r.bits(2);
        info.frame = r.bits(seq.bits);
        info.field = seq.fields && r.bit() ? 1 + r.bit() : 0;
      }
      if (type === 7 && !info.codec && nal.length > 4) {
        info.codec = `avc1.${[nal[1], nal[2], nal[3]].map((x) => x.toString(16).padStart(2, '0')).join('')}`;
        const r = bitReader(rbsp(nal.subarray(4), 96));
        r.ue();                                              // the parameter set's number
        info.depth = 8;
        seq.planes = false;
        if ([100, 110, 122, 244, 44, 83, 86, 118, 128, 138, 139, 134, 135].includes(nal[1])) {
          const chroma = r.ue();
          if (chroma === 3) seq.planes = r.bit() === 1;
          info.depth = 8 + r.ue();
          r.ue(); r.bit();
          if (r.bit()) {                                     // scaling lists, stepped over
            for (let i = 0; i < (chroma === 3 ? 12 : 8); i++) {
              if (!r.bit()) continue;
              let last = 8, next = 8;
              for (let j = 0; j < (i < 6 ? 16 : 64); j++) {
                if (next) next = (last + r.se() + 256) % 256;
                last = next || last;
              }
            }
          }
        }
        seq.bits = r.ue() + 4;                               // log2_max_frame_num
        const poc = r.ue();
        if (poc === 0) r.ue();
        else if (poc === 1) { r.bit(); r.se(); r.se(); for (let i = Math.min(r.ue(), 255); i > 0; i--) r.se(); }   // 255 at most by the standard: a stream that says billions is not followed there
        r.ue(); r.bit();
        const across = r.ue() + 1, down = r.ue() + 1;        // in macroblocks; a picture sent as fields counts half its height
        info.interlaced = !r.bit();                          // frame_mbs_only_flag
        seq.fields = info.interlaced;
        // The picture's size in pixels, less what the stream says to cut
        // off its edges (1,080 lines are sent as 1,088).
        const fields = info.interlaced ? 2 : 1;
        if (info.interlaced) r.bit();
        r.bit();
        const cut = r.bit() ? [r.ue(), r.ue(), r.ue(), r.ue()] : [0, 0, 0, 0];
        info.width = across * 16 - 2 * (cut[0] + cut[1]);
        info.height = down * 16 * fields - 2 * fields * (cut[2] + cut[3]);
      }
    }
  }
  // A sequence's parameters without an IDR picture is how a broadcast
  // marks a place to start from where it sends none.
  if (info.codec && codec !== 'hevc') info.key = true;
  return info;
}

/** avcC, an MP4's word for an H.264 stream, from a key picture's parameter sets. Null without them. */
export function avcConfig(units) {
  const sps = units.find((n) => (n[0] & 0x1f) === 7), pps = units.find((n) => (n[0] & 0x1f) === 8);
  if (!sps || !pps) return null;
  const out = new Uint8Array(11 + sps.length + pps.length + 4);
  out.set([1, sps[1], sps[2], sps[3], 0xff, 0xe1, sps.length >> 8, sps.length & 0xff]);
  out.set(sps, 8);
  out.set([1, pps.length >> 8, pps.length & 0xff], 8 + sps.length);
  out.set(pps, 11 + sps.length);
  out.set([0xfd, 0xf8, 0xf8, 0], 11 + sps.length + pps.length);
  return out;
}

const u8 = (...values) => new Uint8Array(values);
function joined(parts) {
  let size = 0;
  for (const p of parts) size += p.length;
  const out = new Uint8Array(size);
  let at = 0;
  for (const p of parts) { out.set(p, at); at += p.length; }
  return out;
}

/** hvcC from a key picture's parameter sets: the profile's bytes are at fixed places of the SPS. */
export function hevcConfig(units, depth) {
  const of = (type) => units.filter((n) => ((n[0] >> 1) & 0x3f) === type);
  const sps = of(33)[0];
  if (!sps || !of(34).length) return null;
  const b = [];
  for (let i = 0; i < sps.length && b.length < 16; i++) {
    if (i >= 2 && sps[i] === 3 && sps[i - 1] === 0 && sps[i - 2] === 0) continue;
    b.push(sps[i]);
  }
  const arrays = [32, 33, 34].map((type) => [type, of(type)]).filter(([, list]) => /** @type {Uint8Array[]} */ (list).length);
  return joined([
    u8(1, ...b.slice(3, 15), 0xf0, 0, 0xfc, 0xfd, 0xf8 | (depth - 8), 0xf8 | (depth - 8), 0, 0, 0x0f, arrays.length),
    ...arrays.flatMap(([type, list]) => [u8(0x80 | /** @type {number} */ (type), 0, /** @type {Uint8Array[]} */ (list).length), .../** @type {Uint8Array[]} */ (list).map((nal) => joined([u8(nal.length >> 8, nal.length & 0xff), nal]))]),
  ]);
}

/* -------------------------------------------------------------- the sound */

const AAC_RATES = [96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350];
const AC3_RATES = [48000, 44100, 32000];
const AC3_KBPS = [32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 384, 448, 512, 576, 640];
const AC3_CHANNELS = [2, 1, 2, 3, 3, 4, 4, 5];
const MP2_KBPS = [0, 32, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 384];
const MP2_RATES = [44100, 48000, 32000];

/**
 * @typedef {{ size: number, skip: number, samples: number, rate: number, channels: number, priv: Uint8Array, extends?: boolean }} FrameHead
 */

/** The frame that starts at `at`, or null when none does. Each codec's header read for what MP4 needs. */
const HEADS = {
  /** @returns {FrameHead|null} */
  aac(b, at) {
    if (b[at] !== 0xff || (b[at + 1] & 0xf6) !== 0xf0) return null;
    const rateIndex = (b[at + 2] >> 2) & 0x0f;
    const channels = ((b[at + 2] & 1) << 2) | (b[at + 3] >> 6);
    const size = ((b[at + 3] & 3) << 11) | (b[at + 4] << 3) | (b[at + 5] >> 5);
    const skip = b[at + 1] & 1 ? 7 : 9;
    if (size <= skip || !AAC_RATES[rateIndex]) return null;
    const object = (b[at + 2] >> 6) + 1;
    // The AudioSpecificConfig the frames' headers add up to.
    const priv = new Uint8Array([(object << 3) | (rateIndex >> 1), ((rateIndex & 1) << 7) | (channels << 3)]);
    return { size, skip, samples: 1024, rate: AAC_RATES[rateIndex], channels: channels || 2, priv };
  },
  /** @returns {FrameHead|null} */
  mp2(b, at) {
    if (b[at] !== 0xff || (b[at + 1] & 0xfe) !== 0xfc) return null;   // MPEG-1, layer II
    const kbps = MP2_KBPS[b[at + 2] >> 4], rate = MP2_RATES[(b[at + 2] >> 2) & 3];
    if (!kbps || !rate) return null;
    const size = Math.floor(144000 * kbps / rate) + ((b[at + 2] >> 1) & 1);
    return { size, skip: 0, samples: 1152, rate, channels: (b[at + 3] >> 6) === 3 ? 1 : 2, priv: new Uint8Array(0) };
  },
  /** @returns {FrameHead|null} */
  ac3(b, at) {
    if (b[at] !== 0x0b || b[at + 1] !== 0x77 || (b[at + 5] >> 3) > 10) return null;
    const fscod = b[at + 4] >> 6, code = b[at + 4] & 0x3f;
    const kbps = AC3_KBPS[code >> 1];
    if (fscod === 3 || !kbps) return null;
    const size = fscod === 1 ? 2 * (Math.floor(320 * kbps / 147) + (code & 1)) : fscod === 0 ? 4 * kbps : 6 * kbps;
    const r = bitReader(b.subarray(at + 5, at + 8));
    const bsid = r.bits(5), bsmod = r.bits(3), acmod = r.bits(3);
    if ((acmod & 1) && acmod !== 1) r.bits(2);
    if (acmod & 4) r.bits(2);
    if (acmod === 2) r.bits(2);
    const lfe = r.bit();
    // The dac3 box: sample rate, stream identification and mode, channels, bit rate.
    const v = (fscod << 22) | (bsid << 17) | (bsmod << 14) | (acmod << 11) | (lfe << 10) | ((code >> 1) << 5);
    return { size, skip: 0, samples: 1536, rate: AC3_RATES[fscod], channels: AC3_CHANNELS[acmod] + lfe, priv: new Uint8Array([v >> 16, (v >> 8) & 0xff, v & 0xff]) };
  },
  /** @returns {FrameHead|null} */
  eac3(b, at) {
    if (b[at] !== 0x0b || b[at + 1] !== 0x77 || (b[at + 5] >> 3) <= 10) return null;
    const size = 2 * ((((b[at + 2] & 7) << 8) | b[at + 3]) + 1);
    const fscod = b[at + 4] >> 6;
    if (fscod === 3) return null;                            // the halved rates: not seen in a broadcast
    const blocks = [1, 2, 3, 6][(b[at + 4] >> 4) & 3];
    const acmod = (b[at + 4] >> 1) & 7, lfe = b[at + 4] & 1;
    const bsid = b[at + 5] >> 3;
    // The dec3 box for one independent stream: a nominal bit rate, then
    // the rate, the stream's identification, its channels, none dependent.
    const v = (fscod << 22) | (bsid << 17) | (acmod << 9) | (lfe << 8);
    const rate = AC3_RATES[fscod];
    const kbps = Math.round(size * 8 * rate / (blocks * 256) / 1000);
    return {
      size, skip: 0, samples: blocks * 256, rate, channels: AC3_CHANNELS[acmod] + lfe,
      priv: new Uint8Array([(kbps >> 5) & 0xff, (kbps & 0x1f) << 3, v >> 16, (v >> 8) & 0xff, v & 0xff]),
      // A dependent stream (the channels beyond 5.1) belongs to the frame before it.
      extends: (b[at + 2] >> 6) === 1,
    };
  },
};

export const SOUND_CODECS = Object.keys(HEADS);

/**
 * A sound stream's pieces cut into its frames. A frame may lie across two
 * pieces, so what is left over waits for the next.
 */
export class FrameSplitter {
  /** @param {string} codec one of SOUND_CODECS */
  constructor(codec) {
    this.head = HEADS[codec];
    this.rest = new Uint8Array(0);
  }

  /**
   * @param {Uint8Array} data
   * @returns {{ data: Uint8Array, head: FrameHead }[]}
   */
  push(data) {
    let b = data;
    if (this.rest.length) { b = new Uint8Array(this.rest.length + data.length); b.set(this.rest); b.set(data, this.rest.length); }
    const out = [];
    let at = 0;
    while (at + 8 <= b.length) {
      const head = this.head(b, at);
      if (!head) { at++; continue; }
      if (at + head.size > b.length) break;
      const frame = b.subarray(at + head.skip, at + head.size);
      const last = out[out.length - 1];
      if (head.extends && last) {
        const joined = new Uint8Array(last.data.length + frame.length);
        joined.set(last.data); joined.set(frame, last.data.length);
        last.data = joined;
      } else if (!head.extends) out.push({ data: frame, head });
      at += head.size;
    }
    this.rest = b.slice(at);
    return out;
  }

  reset() { this.rest = new Uint8Array(0); }
}
