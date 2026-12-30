// @ts-check
// FFmpeg's H.264 and MPEG-2 decoders for the pictures the browser's own does not read.
//
// A recording is compressed with the browser's decoder (WebCodecs) wherever
// that reads the stream (js/compress.js). Chrome's does not read an
// interlaced channel sent as fields, as every real interlaced channel
// measured is; this one does, at 81 pictures a second of 1080 lines when
// measured, three times the 25 such a channel sends. MPEG-2, which older
// channels still send, no browser decodes at all. The decoder itself is
// vendor/ffvideo (built from FFmpeg, LGPL 2.1+, by dev/wasm/build.sh) and
// runs in a worker (js/ffvideoworker.js).
//
// SoftDecoder has the shape of WebCodecs' VideoDecoder as far as the
// compressor uses it, so that either stands behind the same lines:
// decode() a whole picture of the stream, pictures out through `output` as
// VideoFrames in the order they are shown, decodeQueueSize and the
// `dequeue` event for knowing when to give more, flush(), close().

// H.273's numbers as WebCodecs names them; what has no name is left unsaid.
const PRIMARIES = { 1: 'bt709', 5: 'bt470bg', 6: 'smpte170m', 9: 'bt2020', 12: 'smpte432' };
const TRANSFER = { 1: 'bt709', 6: 'smpte170m', 8: 'linear', 13: 'iec61966-2-1', 16: 'pq', 18: 'hlg' };
const MATRIX = { 0: 'rgb', 1: 'bt709', 5: 'bt470bg', 6: 'smpte170m', 9: 'bt2020-ncl' };

/** The codecs the decoder reads, as js/tsdemux.js names them. */
export const SOFT_CODECS = ['h264', 'mpeg2'];

/** Whether the decoder can be had here at all: a worker of modules and WebAssembly. */
export const softDecoding = () => typeof Worker !== 'undefined' && typeof WebAssembly !== 'undefined' && typeof VideoFrame !== 'undefined';

export class SoftDecoder extends EventTarget {
  /** @param {{ output: (frame: VideoFrame) => void, error: (err: Error) => void, codec?: string }} init codec: 'h264' or 'mpeg2' */
  constructor({ output, error, codec = 'h264' }) {
    super();
    this.output = output;
    this.error = error;
    this.state = 'configured';
    this.decodeQueueSize = 0;
    this.flushes = 0;
    /** @type {Map<number, () => void>} */
    this.waiting = new Map();
    this.worker = new Worker(new URL('./ffvideoworker.js', import.meta.url), { type: 'module' });
    this.worker.onmessage = (event) => this.heard(event.data);
    this.worker.onerror = (event) => this.lost(new Error(event.message || 'the decoder\'s worker failed'));
    this.worker.postMessage({ codec });
  }

  /** As VideoDecoder's: nothing to say, the stream says what it is. */
  configure() {}

  /** @param {{ data: Uint8Array, timestamp: number }} picture a whole picture of the stream, Annex B */
  decode({ data, timestamp }) {
    if (this.state !== 'configured') return;
    this.decodeQueueSize++;
    const copy = data.slice();
    this.worker.postMessage({ decode: copy.buffer, pts: timestamp }, [copy.buffer]);
  }

  heard(msg) {
    if (this.state !== 'configured') return;
    if (msg.error) return this.lost(new Error(msg.error));
    if (msg.taken) {
      this.decodeQueueSize--;
      this.dispatchEvent(new Event('dequeue'));
    } else if (msg.flushed !== undefined) {
      this.waiting.get(msg.flushed)?.();
      this.waiting.delete(msg.flushed);
    } else if (msg.frame) {
      const { width, height, sar, colour } = msg;
      // An SD picture's pixels are not square: it is shown wider than it is stored.
      const wide = sar[0] > 0 && sar[1] > 0 ? Math.round(width * sar[0] / sar[1]) : width;
      this.output(new VideoFrame(new Uint8Array(msg.frame), {
        format: 'I420', codedWidth: width, codedHeight: height, timestamp: msg.pts,
        displayWidth: wide - (wide % 2), displayHeight: height,
        colorSpace: { primaries: PRIMARIES[colour[0]] || null, transfer: TRANSFER[colour[1]] || null, matrix: MATRIX[colour[2]] || null, fullRange: colour[3] },
      }));
    }
  }

  lost(err) {
    if (this.state !== 'configured') return;
    this.close();
    this.error(err);
  }

  /** Resolves when every picture given has come out. */
  flush() {
    if (this.state !== 'configured') return Promise.reject(new Error('the decoder is closed'));
    const id = ++this.flushes;
    return new Promise((resolve) => {
      this.waiting.set(id, () => resolve(undefined));
      this.worker.postMessage({ flush: id });
    });
  }

  close() {
    if (this.state === 'closed') return;
    this.state = 'closed';
    this.worker.terminate();
    for (const done of this.waiting.values()) done();
    this.waiting.clear();
  }
}
