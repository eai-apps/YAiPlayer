// @ts-check
// The sound of an HLS channel that sends it apart from the picture, put
// back beside the picture in a recording.
//
// A master playlist may name the sound as a rendition of its own
// (#EXT-X-MEDIA:TYPE=AUDIO with a URI): the variant's segments then hold
// the picture alone, and a recording made of them was silent. Of 221
// channels in one public Italian playlist, 28 were sent so, in the three
// forms HLS allows, and each is joined here without decoding anything:
//
//  - MPEG-TS and MPEG-TS: the sound's packets go between the picture's,
//    under a packet identifier the picture does not use, and the table
//    that says what the programme holds (the PMT) is written anew to name
//    both. The sound's own tables are left out.
//  - MPEG-TS and "packed audio": the sound is bare AAC frames (ADTS) after
//    an ID3 tag that says their time. The frames are wrapped into PES
//    packets with that time and go in as above.
//  - fragmented MP4 and fragmented MP4: the two initialisation sections
//    become one that describes both tracks, the sound's under a track
//    number the picture does not use, and each of the sound's fragments
//    is given that number and follows the picture's.
//
// A pair this module cannot read (packed AC-3 or MP3, a table that runs
// over one packet, two sound tracks in one file) is written as before,
// the picture alone: a silent recording is better than none.

import { children } from './mp4file.js';

const PACKET = 188;
const NULL_PID = 0x1fff;
const AAC = 0x0f;
// The stream types that are sound: MPEG audio, AAC in its two wrappings,
// AC-3 and E-AC-3 as American broadcasts number them.
const SOUND_TYPES = new Set([0x03, 0x04, AAC, 0x11, 0x81, 0x87]);
// How many AAC frames share one PES packet: about a sixth of a second, so
// that the sound is never far from its picture in the file.
const FRAMES_PER_PES = 8;
const AAC_RATES = [96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350];
const TIMESTAMP_OWNER = 'com.apple.streaming.transportStreamTimestamp';

/**
 * @typedef {{type: number, pid: number, info: Uint8Array}} TsStream
 * @typedef {{pmtPid: number, head: Uint8Array, streams: TsStream[]}} TsProgram
 */

const pidAt = (/** @type {Uint8Array} */ b, /** @type {number} */ at) => ((b[at + 1] & 0x1f) << 8) | b[at + 2];

/** Where a packet's payload starts, or -1 when it has none. */
function payloadAt(b, at) {
  const control = (b[at + 3] >> 4) & 3;
  if (!(control & 1)) return -1;
  const from = at + 4 + (control & 2 ? 1 + b[at + 4] : 0);
  return from < at + PACKET ? from : -1;
}

/**
 * What an MPEG-TS segment says it holds: the first programme of its PAT
 * and that programme's map, each read from a section that fits in one
 * packet. `head` is the map's section up to its list of streams.
 * @param {Uint8Array} bytes
 * @returns {TsProgram|null}
 */
export function tsProgram(bytes) {
  let pmtPid = -1;
  for (let at = 0; at + PACKET <= bytes.length; at += PACKET) {
    if (bytes[at] !== 0x47) return null;
    if (!(bytes[at + 1] & 0x40)) continue;
    const pid = pidAt(bytes, at);
    if (pid !== 0 && pid !== pmtPid) continue;
    let p = payloadAt(bytes, at);
    if (p < 0) continue;
    p += 1 + bytes[p];
    const end = at + PACKET;
    if (p + 12 > end) continue;
    const stop = p + 3 + (((bytes[p + 1] & 0x0f) << 8) | bytes[p + 2]) - 4;
    if (stop > end) continue;
    if (pid === 0 && bytes[p] === 0x00) {
      for (let i = p + 8; i + 4 <= stop; i += 4) {
        if ((bytes[i] << 8) | bytes[i + 1]) { pmtPid = ((bytes[i + 2] & 0x1f) << 8) | bytes[i + 3]; break; }
      }
    } else if (pid === pmtPid && bytes[p] === 0x02) {
      let i = p + 12 + (((bytes[p + 10] & 0x0f) << 8) | bytes[p + 11]);
      const head = bytes.slice(p, i);
      /** @type {TsStream[]} */
      const streams = [];
      while (i + 5 <= stop) {
        const length = ((bytes[i + 3] & 0x0f) << 8) | bytes[i + 4];
        streams.push({ type: bytes[i], pid: ((bytes[i + 1] & 0x1f) << 8) | bytes[i + 2], info: bytes.slice(i + 5, i + 5 + length) });
        i += 5 + length;
      }
      return { pmtPid, head, streams };
    }
  }
  return null;
}

/** The checksum of a table's section (CRC-32/MPEG-2). */
function crc32(bytes) {
  let crc = 0xffffffff;
  for (const byte of bytes) {
    crc ^= byte << 24;
    for (let i = 0; i < 8; i++) crc = crc & 0x80000000 ? (crc << 1) ^ 0x04c11db7 : crc << 1;
  }
  return crc >>> 0;
}

/**
 * The payload of a packet that carries a programme map naming `streams`,
 * or null when the section would not fit in one packet.
 * @param {Uint8Array} head
 * @param {TsStream[]} streams
 */
function pmtPayload(head, streams) {
  const list = streams.flatMap((s) => [s.type, 0xe0 | (s.pid >> 8), s.pid & 0xff, 0xf0 | (s.info.length >> 8), s.info.length & 0xff, ...s.info]);
  const length = head.length - 3 + list.length + 4;
  if (length + 4 > PACKET - 4) return null;
  const payload = new Uint8Array(PACKET - 4).fill(0xff);
  payload[0] = 0;                               // the section starts at once
  const section = payload.subarray(1, 4 + length);
  section.set(head);
  section.set(list, head.length);
  section[1] = (head[1] & 0xf0) | (length >> 8);
  section[2] = length & 0xff;
  new DataView(section.buffer, section.byteOffset).setUint32(length - 1, crc32(section.subarray(0, length - 1)));
  return payload;
}

/**
 * A packed audio segment read: the time its ID3 tag gives (90 kHz, null
 * without one), its AAC frames and their sample rate. Null when it holds
 * no AAC frame.
 * @param {Uint8Array} b
 */
export function packedAac(b) {
  let at = 0;
  /** @type {number|null} */
  let pts = null;
  while (at + 10 <= b.length && b[at] === 0x49 && b[at + 1] === 0x44 && b[at + 2] === 0x33) {
    const end = at + 10 + (((b[at + 6] & 0x7f) << 21) | ((b[at + 7] & 0x7f) << 14) | ((b[at + 8] & 0x7f) << 7) | (b[at + 9] & 0x7f));
    for (let i = at + 10; pts === null && i + TIMESTAMP_OWNER.length + 9 <= Math.min(end, b.length); i++) {
      let same = b[i + TIMESTAMP_OWNER.length] === 0;
      for (let k = 0; same && k < TIMESTAMP_OWNER.length; k++) same = b[i + k] === TIMESTAMP_OWNER.charCodeAt(k);
      if (!same) continue;
      const t = i + TIMESTAMP_OWNER.length + 1;
      pts = (b[t + 3] & 1) * 2 ** 32 + ((b[t + 4] << 24) >>> 0) + (b[t + 5] << 16) + (b[t + 6] << 8) + b[t + 7];
    }
    at = end;
  }
  /** @type {Uint8Array[]} */
  const frames = [];
  let rate = 0;
  while (at + 7 <= b.length && b[at] === 0xff && (b[at + 1] & 0xf6) === 0xf0) {
    const length = ((b[at + 3] & 3) << 11) | (b[at + 4] << 3) | (b[at + 5] >> 5);
    if (length < 7 || at + length > b.length) break;
    rate = AAC_RATES[(b[at + 2] >> 2) & 0x0f] || rate;
    frames.push(b.subarray(at, at + length));
    at += length;
  }
  return frames.length && rate ? { pts, frames, rate } : null;
}

/** A PES packet of sound: the frames under one time stamp. */
function pes(frames, pts) {
  const size = frames.reduce((n, f) => n + f.length, 0);
  const out = new Uint8Array(14 + size);
  const t = pts % 2 ** 33;
  const high = Math.floor(t / 2 ** 30) & 7;
  const mid = Math.floor(t / 2 ** 15) & 0x7fff;
  const low = t & 0x7fff;
  out.set([0, 0, 1, 0xc0, (size + 8) >> 8, (size + 8) & 0xff, 0x80, 0x80, 5,
    0x21 | (high << 1), mid >> 7, ((mid & 0x7f) << 1) | 1, low >> 7, ((low & 0x7f) << 1) | 1]);
  let at = 14;
  for (const frame of frames) { out.set(frame, at); at += frame.length; }
  return out;
}

/**
 * The sound of a recording joined to its picture, segment by segment. One
 * for each recording's connection: it keeps what must run on from one
 * segment to the next.
 */
export class SoundJoiner {
  constructor() {
    /** The sound's track number in a fragmented MP4, once init() has joined the two. */
    this.track = 0;
    /** The packet identifiers the sound was given, by its own. @type {Map<number, number>} */
    this.pids = new Map();
    /** @type {Uint8Array|null} the programme map's payload, naming both */
    this.pmt = null;
    this.counter = 0;          // the continuity counter of packed sound's packets
    this.next = 0;             // where packed sound without a time stamp goes on
  }

  /**
   * The initialisation sections of the picture and of the sound as one,
   * or null when they are not a pair this can join.
   * @param {Uint8Array} video
   * @param {Uint8Array} audio
   */
  init(video, audio) {
    const view = (/** @type {Uint8Array} */ b) => new DataView(b.buffer, b.byteOffset, b.byteLength);
    const moov = children(video, 0, video.length).find((c) => c.type === 'moov');
    const other = children(audio, 0, audio.length).find((c) => c.type === 'moov');
    if (!moov || !other) return null;
    const parts = children(video, moov.body, moov.end);
    const sound = children(audio, other.body, other.end);
    const mvex = parts.find((c) => c.type === 'mvex');
    const traks = sound.filter((c) => c.type === 'trak');
    const soundMvex = sound.find((c) => c.type === 'mvex');
    const trex = soundMvex && children(audio, soundMvex.body, soundMvex.end).find((c) => c.type === 'trex');
    // One track each: a picture's file with a second track has its sound.
    if (!mvex || traks.length !== 1 || !trex || parts.filter((c) => c.type === 'trak').length !== 1) return null;
    // A track header's number lies after its creation and modification
    // times, which are twice as long in version 1.
    const idAt = (/** @type {Uint8Array} */ b, /** @type {{body: number}} */ tkhd) => tkhd.body + (b[tkhd.body] === 1 ? 20 : 12);
    let track = 1;
    for (const trak of parts.filter((c) => c.type === 'trak')) {
      const tkhd = children(video, trak.body, trak.end).find((c) => c.type === 'tkhd');
      if (!tkhd) return null;
      track = Math.max(track, view(video).getUint32(idAt(video, tkhd)) + 1);
    }
    const trak = audio.slice(traks[0].start, traks[0].end);
    const tkhd = children(trak, 8, trak.length).find((c) => c.type === 'tkhd');
    if (!tkhd) return null;
    view(trak).setUint32(idAt(trak, tkhd), track);
    const extends_ = audio.slice(trex.start, trex.end);
    view(extends_).setUint32(12, track);
    const mvhd = parts.find((c) => c.type === 'mvhd');
    const size = moov.end - moov.start + trak.length + extends_.length;
    const out = new Uint8Array(video.length + trak.length + extends_.length);
    let at = 0;
    const put = (/** @type {Uint8Array} */ b) => { out.set(b, at); at += b.length; };
    put(video.subarray(0, moov.start));
    const moovAt = at;
    put(video.subarray(moov.start, moov.start + 8));
    for (const part of parts) {
      if (part.type === 'mvex') continue;
      const from = at;
      put(video.subarray(part.start, part.end));
      // The header's last field is the next free track number.
      if (part === mvhd) view(out).setUint32(from + (part.end - part.start) - 4, track + 1);
    }
    put(trak);
    const mvexAt = at;
    put(video.subarray(mvex.start, mvex.end));
    put(extends_);
    put(video.subarray(moov.end));
    // A box of 2^32 bytes or more says its size elsewhere; no
    // initialisation section is one.
    if (view(video).getUint32(moov.start) !== moov.end - moov.start) return null;
    view(out).setUint32(moovAt, size);
    view(out).setUint32(mvexAt, mvex.end - mvex.start + extends_.length);
    this.track = track;
    return out;
  }

  /**
   * One segment of the picture with the sound of the same time: what to
   * write, in order.
   * @param {Uint8Array} video
   * @param {Uint8Array[]} audio
   * @returns {Uint8Array[]}
   */
  segment(video, audio) {
    if (this.track) return [video, ...audio.map((a) => this.fragments(a))];
    return [this.interleaved(video, audio) || video];
  }

  /** The sound's fragments under its track number in the joined file. */
  fragments(audio) {
    const kept = children(audio, 0, audio.length).filter((c) => c.type === 'moof' || c.type === 'mdat');
    const out = new Uint8Array(kept.reduce((n, c) => n + c.end - c.start, 0));
    let at = 0;
    for (const box of kept) {
      out.set(audio.subarray(box.start, box.end), at);
      if (box.type === 'moof') {
        for (const traf of children(out, at + 8, at + box.end - box.start)) {
          if (traf.type !== 'traf') continue;
          const tfhd = children(out, traf.body, traf.end).find((c) => c.type === 'tfhd');
          if (tfhd) new DataView(out.buffer).setUint32(tfhd.body + 4, this.track);
        }
      }
      at += box.end - box.start;
    }
    return out;
  }

  /** An MPEG-TS segment with the sound's packets spread evenly through it, or null. */
  interleaved(video, audio) {
    const programme = tsProgram(video);
    if (!programme) return null;
    // A playlist may name the sound apart and still send it with the
    // picture: joined, such a recording had every sound track twice.
    const sounds = new Set(programme.streams.filter((s) => SOUND_TYPES.has(s.type)).map((s) => s.pid));
    if (sounds.size) for (let at = 0; at + PACKET <= video.length; at += PACKET) if (sounds.has(pidAt(video, at))) return null;
    const used = new Set([0, NULL_PID, programme.pmtPid, ...programme.streams.map((s) => s.pid)]);
    const free = (/** @type {number} */ pid) => {
      let to = this.pids.get(pid);
      if (to === undefined) {
        // Packed sound has no identifier of its own (-1), and those under
        // 0x20 are the standard's.
        to = pid < 0x20 ? 0x100 : pid;
        while (used.has(to)) to++;
        this.pids.set(pid, to);
      }
      used.add(to);
      return to;
    };
    /** @type {Uint8Array[]} */
    const packets = [];
    /** @type {TsStream[]} */
    let streams = [];
    let heard = false;
    for (const part of audio) {
      const own = tsProgram(part);
      if (own) {
        streams = own.streams.map((s) => ({ ...s, pid: free(s.pid) }));
        heard = true;
        for (let at = 0; at + PACKET <= part.length; at += PACKET) {
          const to = this.pids.get(pidAt(part, at));
          if (to === undefined || !own.streams.some((s) => s.pid === pidAt(part, at))) continue;
          const packet = part.slice(at, at + PACKET);
          packet[1] = (packet[1] & 0xe0) | (to >> 8);
          packet[2] = to & 0xff;
          packets.push(packet);
        }
        continue;
      }
      const packed = part[0] === 0x47 ? null : packedAac(part);
      if (!packed) return null;
      const pid = free(-1);
      streams = [{ type: AAC, pid, info: new Uint8Array(0) }];
      heard = true;
      const start = packed.pts ?? this.next;
      const step = 1024 * 90000 / packed.rate;
      for (let i = 0; i < packed.frames.length; i += FRAMES_PER_PES) {
        const data = pes(packed.frames.slice(i, i + FRAMES_PER_PES), Math.round(start + i * step));
        for (let at = 0; at < data.length;) {
          const packet = new Uint8Array(PACKET).fill(0xff);
          const left = data.length - at;
          const fill = Math.max(0, PACKET - 4 - left);
          packet.set([0x47, (at ? 0 : 0x40) | (pid >> 8), pid & 0xff, (fill ? 0x30 : 0x10) | this.counter]);
          // What a packet has to spare is an adaptation field of nothing
          // but stuffing: its length, no flags, and 0xff.
          if (fill) { packet[4] = fill - 1; if (fill > 1) packet[5] = 0; }
          packet.set(data.subarray(at, at + PACKET - 4 - fill), 4 + fill);
          this.counter = (this.counter + 1) & 0x0f;
          at += PACKET - 4 - fill;
          packets.push(packet);
        }
      }
      this.next = start + packed.frames.length * step;
    }
    // The map is kept from the first segment that had sound: one without
    // (the sound's playlist a moment behind) still says the same.
    if (heard) this.pmt = pmtPayload(programme.head, [...programme.streams, ...streams]) || this.pmt;
    if (!this.pmt) return null;
    const count = Math.floor(video.length / PACKET);
    const out = new Uint8Array((count + packets.length) * PACKET);
    let at = 0;
    let next = 0;
    for (let i = 0; i < count; i++) {
      const from = i * PACKET;
      out.set(video.subarray(from, from + PACKET), at);
      if (pidAt(video, from) === programme.pmtPid && video[from + 1] & 0x40) {
        out[at + 3] = 0x10 | (out[at + 3] & 0x0f);
        out.set(this.pmt, at + 4);
      }
      at += PACKET;
      while (next < packets.length && (next + 1) * count <= (i + 1) * packets.length) { out.set(packets[next++], at); at += PACKET; }
    }
    return out;
  }
}
