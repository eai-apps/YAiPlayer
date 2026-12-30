// @ts-check
// The worker of js/ffvideo.js: FFmpeg's H.264 and MPEG-2 decoders (vendor/ffvideo)
// away from the page's thread. A 1080-line picture takes it twelve
// milliseconds, twenty-five times a second, which on the page's own thread
// would be felt in every scroll.
//
// In: { codec } first ('h264' or 'mpeg2'), then { decode: ArrayBuffer, pts }
// for a whole picture of the stream,
// { flush: id } at its end. Out: { frame, width, height, pts, … } for each
// picture, its three planes packed line after line into one buffer;
// { taken: true } when a picture of the stream has been worked through,
// { flushed: id }, and { error } when the decoder cannot go on.

import createFfVideo from '../vendor/ffvideo/ffvideo.js';

const scope = /** @type {any} */ (self);
/** @type {any} */
let m = null;
let ctx = 0;
let input = 0, inputSize = 0;
let failed = false;

const fail = (/** @type {string} */ message) => { if (!failed) { failed = true; scope.postMessage({ error: message }); } };

/** Every picture the decoder has ready, handed to the page. */
function take() {
  for (;;) {
    const r = m._fv_receive(ctx);
    if (r === 0) return;
    if (r < 0) return fail('the decoder gave up on a picture');
    if (!m._fv_plain(ctx)) return fail('a picture that is not 4:2:0 at 8 bits');
    const width = m._fv_width(ctx), height = m._fv_height(ctx);
    const cw = (width + 1) >> 1, ch = (height + 1) >> 1;
    const out = new Uint8Array(width * height + 2 * cw * ch);
    let at = 0;
    for (let plane = 0; plane < 3; plane++) {
      const from = m._fv_plane(ctx, plane), stride = m._fv_stride(ctx, plane);
      const w = plane ? cw : width, h = plane ? ch : height;
      // Read anew each time: the heap moves when the decoder's memory grows.
      const heap = m.HEAPU8;
      for (let y = 0; y < h; y++) { out.set(heap.subarray(from + y * stride, from + y * stride + w), at); at += w; }
    }
    scope.postMessage({
      frame: out.buffer, width, height, pts: m._fv_pts(ctx), interlaced: m._fv_interlaced(ctx) === 1,
      sar: [m._fv_sar_num(ctx), m._fv_sar_den(ctx)],
      colour: [m._fv_primaries(ctx), m._fv_transfer(ctx), m._fv_matrix(ctx), m._fv_full_range(ctx) === 1],
    }, [out.buffer]);
  }
}

// One message at a time, in the order they came: the module loads once, before the first.
let chain = Promise.resolve();
scope.onmessage = (/** @type {MessageEvent} */ event) => {
  chain = chain.then(async () => {
    const msg = event.data;
    try {
      if (msg.codec) {
        m = await createFfVideo();
        ctx = m._fv_open(msg.codec === 'mpeg2' ? 1 : 0);
        if (!ctx) fail('the decoder could not be opened');
        return;
      }
      if (!ctx) return;
      if (msg.decode && !failed) {
        const data = new Uint8Array(msg.decode);
        if (data.length > inputSize) {
          if (input) m._free(input);
          inputSize = data.length * 2;
          input = m._malloc(inputSize);
        }
        m.HEAPU8.set(data, input);
        // A picture the decoder will not take is one lost, not the end:
        // what it had before stands, and the next key picture mends it.
        m._fv_send(ctx, input, data.length, msg.pts);
        take();
        scope.postMessage({ taken: true });
      } else if (msg.decode) {
        scope.postMessage({ taken: true });
      } else if (msg.flush !== undefined) {
        if (!failed) { m._fv_drain(ctx); take(); }
        scope.postMessage({ flushed: msg.flush });
      }
    } catch (err) {
      fail(String(/** @type {any} */ (err)?.message || err));
      if (msg.decode) scope.postMessage({ taken: true });
      if (msg.flush !== undefined) scope.postMessage({ flushed: msg.flush });
    }
  });
};
