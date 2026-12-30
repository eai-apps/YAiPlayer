// @ts-check
// A live channel the browser does not show, played all the same.
//
// Chrome draws nothing of an interlaced channel sent as fields (every real
// interlaced channel measured is one), and no browser decodes MPEG-2. Such
// a channel came in at its full rate and the picture stayed black until
// the player gave up. Here its stream goes the way a compressed recording
// does (js/compress.js): FFmpeg's decoder in a worker (js/ffvideo.js), the
// browser's own H.264 encoder, fragmented MP4, and the fragments are given
// to MediaSource as they are made. The picture is a few seconds behind the
// broadcast and has been encoded twice, and the processor works for it;
// that is the price of a picture where there was none.
//
// The stream is asked for with fetch(), which js/streamhub.js answers from
// the channel's shared connection, so a recording of the same channel
// takes no second connection.

import { Compressor } from './compress.js';
import { newMediaSource, attachMediaSource, appendOnce, removeNow, mse } from './mp4.js';
import { softDecoding } from './ffvideo.js';
import { ios, inApp, remote } from './platform.js';

// A part of the stream is given to the decoder when it is this old or this
// large: the fragments it becomes are what the picture is fed in.
const PART_MS = 400;
const PART_BYTES = 1024 * 1024;
// How much of what has been played is kept in the buffer.
const KEEP_BEHIND = 30;

/** Whether this way of playing is to be had: a browser with the encoder, MediaSource and the decoder's worker; not the apps, which have players of their own. */
export const softPlayable = () => !ios && !inApp && !remote && softDecoding() && typeof VideoEncoder !== 'undefined' && Boolean(mse());

export class SoftPlayer {
  /**
   * @param {HTMLVideoElement} video
   * @param {string} url the channel's MPEG-TS address
   * @param {{ onError?: (err: any) => void, onFirstAppend?: () => void, onAnswer?: () => void }} [on]
   */
  constructor(video, url, { onError = () => {}, onFirstAppend = () => {}, onAnswer = () => {} } = {}) {
    this.video = video;
    this.url = url;
    this.onError = onError;
    this.onFirstAppend = onFirstAppend;
    this.onAnswer = onAnswer;
    this.ctrl = new AbortController();
    this.destroyed = false;
    /** @type {MediaSource|null} */
    this.ms = null;
    /** @type {SourceBuffer|null} */
    this.sb = null;
    /** @type {string|null} */
    this.objectUrl = null;
    /** @type {Compressor|null} */
    this.comp = null;
    /** @type {Map<number, Uint8Array>} the stream's parts not yet let go of */
    this.parts = new Map();
    this.made = 0;
    /** @type {Error|null} */
    this.ended = null;
    /** @type {(() => void)|null} */
    this.wake = null;
  }

  /** Whether there is stream at hand still being made into picture: a picture that stands still then waits for this computer, not for the provider. */
  get working() {
    return Boolean(this.comp) && !this.destroyed && !this.ended && !this.wake;
  }

  /** Runs until destroy(); what stops it is told to onError. */
  async start() {
    try {
      await this.run();
    } catch (err) {
      if (this.destroyed || /** @type {{name?: string}} */ (err)?.name === 'AbortError') return;
      this.onError(err);
    }
  }

  async run() {
    const ms = this.ms = newMediaSource(this.video);
    this.objectUrl = attachMediaSource(this.video, ms);
    await new Promise((resolve) => ms.addEventListener('sourceopen', resolve, { once: true }));
    const res = await fetch(this.url, { signal: this.ctrl.signal });
    if (!res.ok || !res.body) throw Object.assign(new Error(`HTTP ${res.status}`), { status: res.status });
    this.gather(res.body.getReader());
    const types = /** @type {typeof MediaSource} */ (mse());
    const comp = this.comp = new Compressor({
      format: 'h264', quality: 'high',
      // AAC is what MediaSource takes everywhere; MPEG audio where it says so.
      play: { sound: (codec) => codec === 'aac' || (codec === 'mp2' && types.isTypeSupported('audio/mp4; codecs="mp4a.6B"')) },
      io: { read: (index) => this.part(index), write: (index, chunks) => this.append(chunks), remove: async (index) => { this.parts.delete(index); } },
    });
    while (!this.destroyed && !comp.over) await comp.part(comp.readTo);
    if (!this.destroyed) throw new Error(comp.kept ? `the picture cannot be decoded here (${comp.kept})` : comp.fatal?.message || 'the stream ended');
  }

  /** The stream's bytes gathered into parts, each a moment's worth. */
  async gather(reader) {
    /** @type {Uint8Array[]} */
    let chunks = [];
    let size = 0, since = 0;
    const seal = () => {
      if (!size) return;
      const part = new Uint8Array(size);
      let at = 0;
      for (const chunk of chunks) { part.set(chunk, at); at += chunk.length; }
      this.parts.set(this.made++, part);
      chunks = []; size = 0;
      this.wake?.();
    };
    try {
      for (;;) {
        const { done, value } = await reader.read();
        if (done) break;
        if (this.destroyed) return;
        this.onAnswer();
        if (!size) since = performance.now();
        chunks.push(value);
        size += value.length;
        if (size >= PART_BYTES || performance.now() - since >= PART_MS) seal();
      }
      seal();
      this.ended = new Error('the stream ended');
    } catch (err) {
      this.ended = err instanceof Error ? err : new Error(String(err));
    }
    this.wake?.();
  }

  /** A part of the stream, waited for when it has not come yet. */
  async part(index) {
    for (;;) {
      const part = this.parts.get(index);
      if (part) return part;
      if (this.ended) throw this.ended;
      if (this.destroyed) throw new DOMException('The player was closed.', 'AbortError');
      await new Promise((resolve) => { this.wake = () => resolve(undefined); });
      this.wake = null;
    }
  }

  /** The fragments made of a part, given to the picture. */
  async append(chunks) {
    if (this.destroyed || !this.ms || !this.comp) return;
    const first = !this.sb;
    if (!this.sb) this.sb = this.ms.addSourceBuffer(this.comp.mime());
    const sb = this.sb;
    let size = 0;
    for (const chunk of chunks) size += chunk.length;
    const data = new Uint8Array(size);
    let at = 0;
    for (const chunk of chunks) { data.set(chunk, at); at += chunk.length; }
    // What was played long ago makes room for what comes.
    const played = this.video.currentTime;
    if (played > 2 * KEEP_BEHIND) await removeNow(sb, 0, played - KEEP_BEHIND);
    await appendOnce(sb, data);
    if (first) this.onFirstAppend();
  }

  destroy() {
    this.destroyed = true;
    this.ctrl.abort();
    this.comp?.stop();
    this.wake?.();
    this.parts.clear();
    try { if (this.ms && this.ms.readyState === 'open') this.ms.endOfStream(); } catch { /* already closed */ }
    if (this.objectUrl) { URL.revokeObjectURL(this.objectUrl); this.objectUrl = null; }
    this.ms = null;
    this.sb = null;
  }
}
