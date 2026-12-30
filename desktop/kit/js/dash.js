// @ts-check
// Live channels sent as MPEG-DASH (an address ending in .mpd).
//
// A DASH channel is a manifest, an XML file that names the picture and the
// sound as separate tracks of fragmented MP4, each an initialisation
// section and a row of segments, and is asked again every few seconds for
// the new ones. Neither browser plays one by itself, and the libraries
// that do are the size of hls.js; what the channels of a public playlist
// were (three of four within reach, the fourth the same server kind) is
// one narrow form, read here in a few hundred lines and fed to
// MediaSource as the films are (js/mp4.js):
//
//  - a live manifest's last Period, one picture track and one sound track,
//    the picture the best the browser says it plays
//  - segments named by a SegmentTemplate: by number counted from the
//    clock ($Number$ with a duration), or by a SegmentTimeline's times
//    ($Time$, or $Number$ counted along it)
//
// Not read: protected tracks (ContentProtection), which an extension
// cannot play in any case, SegmentBase and SegmentList. A manifest with
// nothing readable fails as a stream whose data cannot be read.

import { newMediaSource, attachMediaSource, appendOnce, removeNow, timeRanges, mse } from './mp4.js';
import { decodeXml } from './xmltv.js';

/**
 * @typedef {{name: string, attrs: Record<string, string>, children: XmlNode[], text: string}} XmlNode
 * @typedef {{url: string, key: number, start: number, duration: number}} DashSegment
 * @typedef {{id: string, kind: string, mime: string, bandwidth: number, width: number, height: number, fps: number, init: string, segments: DashSegment[]}} DashTrack
 * @typedef {{live: boolean, refresh: number, delay: number, tracks: DashTrack[]}} Manifest
 */

// How far behind the newest segment playing starts at most, and how much
// of what has been played is kept in the buffer.
const BACK_LIMIT = 30;
const KEEP_BEHIND = 30;
// A manifest that names its segments by the clock lists none: the last
// minute's are taken as there.
const CLOCK_WINDOW = 60;
// A segment the server does not have yet is asked again on the next
// rounds; after this many it is passed over.
const SEGMENT_TRIES = 5;
// A manifest is the provider's word, and a repeat count or a segment
// length in it is a number anyone can write: no track is read past this
// many segments, hours of a live window, so that a manifest cannot keep
// the page counting.
const MAX_SEGMENTS = 2000;

/**
 * The elements of an XML text as a tree, names without their prefix.
 * @param {string} text
 * @returns {XmlNode}
 */
function parseXml(text) {
  /** @type {XmlNode} */
  const root = { name: '', attrs: {}, children: [], text: '' };
  const stack = [root];
  const tags = /<!--[\s\S]*?-->|<\?[\s\S]*?\?>|<(\/?)([\w:.-]+)((?:[^>"']|"[^"]*"|'[^']*')*?)(\/?)>|([^<]+)/g;
  for (const m of text.matchAll(tags)) {
    const top = stack[stack.length - 1];
    if (m[5] !== undefined) { top.text += m[5]; continue; }
    if (!m[2]) continue;
    if (m[1]) { if (stack.length > 1) stack.pop(); continue; }
    /** @type {XmlNode} */
    const node = { name: m[2].replace(/^.*:/, ''), attrs: {}, children: [], text: '' };
    for (const a of m[3].matchAll(/([\w:.-]+)\s*=\s*(?:"([^"]*)"|'([^']*)')/g)) node.attrs[a[1]] = decodeXml(a[2] ?? a[3] ?? '');
    top.children.push(node);
    if (!m[4]) stack.push(node);
  }
  return root;
}

/** A frame rate as a manifest says it, "25" or "30000/1001"; 0 for none. */
const rate = (/** @type {string} */ text) => { const [n, d] = text.split('/').map(Number); return n / (d || 1) || 0; };

/** An XML duration ("PT4H24M0S", "PT2.661S") in seconds. */
const seconds = (/** @type {string|undefined} */ text) => {
  const m = /^P(?:(\d+)D)?(?:T(?:(\d+)H)?(?:(\d+)M)?(?:([\d.]+)S)?)?$/.exec(text || '');
  return m ? (Number(m[1]) || 0) * 86400 + (Number(m[2]) || 0) * 3600 + (Number(m[3]) || 0) * 60 + (Number(m[4]) || 0) : 0;
};

const resolve = (/** @type {string} */ address, /** @type {string} */ base) => { try { return new URL(address, base).href; } catch { return address; } };

/**
 * A manifest read: its tracks with the segments it names now. `now` is
 * the server's clock as well as it is known (the answer's Date), for a
 * manifest that counts its segments from the clock; one that states the
 * time itself (UTCTiming) is taken at its word. Null for what is no
 * manifest.
 * @param {string} text
 * @param {string} base the manifest's own address
 * @param {number} [now]
 * @returns {Manifest|null}
 */
export function parseMpd(text, base, now = Date.now()) {
  const mpd = parseXml(String(text || '')).children.find((n) => n.name === 'MPD');
  if (!mpd) return null;
  const kids = (/** @type {XmlNode} */ n, /** @type {string} */ name) => n.children.filter((c) => c.name === name);
  const period = kids(mpd, 'Period').at(-1);
  if (!period) return null;
  const based = (/** @type {string} */ from, /** @type {XmlNode} */ n) => { const own = kids(n, 'BaseURL')[0]?.text.trim(); return own ? resolve(own, from) : from; };
  const live = mpd.attrs.type === 'dynamic';
  const stated = kids(mpd, 'UTCTiming').find((u) => /utc:direct/.test(u.attrs.schemeIdUri || ''));
  const clock = Date.parse(stated?.attrs.value || '') || now;
  const periodStart = seconds(period.attrs.start);
  const elapsed = live ? (clock - (Date.parse(mpd.attrs.availabilityStartTime || '') || 0)) / 1000 - periodStart
    : seconds(period.attrs.duration || mpd.attrs.mediaPresentationDuration);
  /** @type {DashTrack[]} */
  const tracks = [];
  for (const set of kids(period, 'AdaptationSet')) {
    for (const rep of kids(set, 'Representation')) {
      const attr = (/** @type {string} */ name) => rep.attrs[name] ?? set.attrs[name] ?? '';
      const mime = attr('mimeType');
      const kind = mime.split('/')[0];
      const templates = [period, set, rep].flatMap((n) => kids(n, 'SegmentTemplate'));
      if (!/^(video|audio)\/mp4$/.test(mime) || !templates.length || kids(set, 'ContentProtection').length || kids(rep, 'ContentProtection').length) continue;
      // The nearer element's word holds: a Representation's over its set's.
      /** @type {Record<string, string>} */
      const tpl = Object.assign({}, ...templates.map((t) => t.attrs));
      const timeline = templates.map((t) => kids(t, 'SegmentTimeline')[0]).filter(Boolean).at(-1);
      if (!tpl.media || !tpl.initialization) continue;
      const from = based(based(based(based(base, mpd), period), set), rep);
      const fill = (/** @type {string} */ pattern, /** @type {number} */ number, /** @type {number} */ time) => resolve(pattern.replace(/\$(RepresentationID|Number|Time|Bandwidth)?(?:%0(\d+)d)?\$/g, (_, what, width) => {
        const value = what === 'RepresentationID' ? rep.attrs.id : what === 'Number' ? number : what === 'Time' ? time : what === 'Bandwidth' ? rep.attrs.bandwidth : '$';
        return String(value).padStart(Number(width) || 0, '0');
      }), from);
      const scale = Number(tpl.timescale) || 1;
      const first = Number(tpl.startNumber ?? 1);
      const shift = Number(tpl.presentationTimeOffset) || 0;
      /** @type {DashSegment[]} */
      const segments = [];
      if (timeline) {
        let time = 0;
        let number = first;
        for (const s of kids(timeline, 'S')) {
          if (s.attrs.t !== undefined) time = Number(s.attrs.t);
          const length = Number(s.attrs.d) || 0;
          for (let again = Math.max(0, Number(s.attrs.r) || 0); again >= 0 && segments.length < MAX_SEGMENTS; again--) {
            segments.push({ url: fill(tpl.media, number, time), key: time, start: (time - shift) / scale + periodStart, duration: length / scale });
            time += length;
            number++;
          }
        }
      } else if (Number(tpl.duration) > 0) {
        // By the clock: every segment whose end has passed is there.
        const length = Number(tpl.duration) / scale;
        const last = live ? Math.floor(elapsed / length) - 1 : Math.ceil(elapsed / length) - 1;
        const from = Math.max(0, live ? last - Math.min(MAX_SEGMENTS, Math.ceil(CLOCK_WINDOW / length)) : 0);
        for (let i = from; i <= last && segments.length < MAX_SEGMENTS; i++) {
          segments.push({ url: fill(tpl.media, first + i, i * Number(tpl.duration)), key: first + i, start: i * length + periodStart, duration: length });
        }
      }
      const codecs = attr('codecs');
      tracks.push({ id: `${kind}:${rep.attrs.id || tracks.length}`, kind, mime: codecs ? `${mime}; codecs="${codecs}"` : mime, bandwidth: Number(rep.attrs.bandwidth) || 0, width: Number(attr('width')) || 0, height: Number(attr('height')) || 0, fps: rate(attr('frameRate')), init: fill(tpl.initialization, 0, 0), segments });
    }
  }
  return { live, refresh: seconds(mpd.attrs.minimumUpdatePeriod), delay: seconds(mpd.attrs.suggestedPresentationDelay), tracks };
}

/**
 * The track of a kind to take: the one taken before while the manifest
 * still names it, else the best of those the browser plays.
 * @param {Manifest} manifest
 * @param {string} kind 'video' or 'audio'
 * @param {{id?: string, plays?: (mime: string) => boolean}} [how]
 * @returns {DashTrack|null}
 */
export function trackOf(manifest, kind, { id = '', plays = () => true } = {}) {
  const own = manifest.tracks.filter((t) => t.kind === kind && t.segments.length);
  return own.find((t) => t.id === id) || own.filter((t) => plays(t.mime)).sort((a, b) => b.width * b.height - a.width * a.height || b.bandwidth - a.bandwidth)[0] || null;
}

/**
 * The key before the segment a live track is joined at: as far behind its
 * newest as the manifest suggests, three segments at the least and half a
 * minute at the most.
 * @param {DashTrack} track
 * @param {number} delay
 */
export function joinKey(track, delay) {
  const last = track.segments[track.segments.length - 1];
  const back = Math.min(BACK_LIMIT, Math.max(delay, 3 * last.duration));
  const first = track.segments.find((s) => s.start >= last.start + last.duration - back) || last;
  return first.key - 1;
}

/**
 * A manifest fetched and read.
 * @param {string} url
 * @param {AbortSignal} signal
 */
export async function loadMpd(url, signal) {
  const res = await fetch(url, { signal, cache: 'no-store', credentials: 'omit' });
  if (!res.ok) throw Object.assign(new Error(`HTTP ${res.status}`), { status: res.status });
  const manifest = parseMpd(await res.text(), res.url || url, Date.parse(res.headers.get('date') || '') || Date.now());
  if (!manifest) throw new Error('the address gave no DASH manifest');
  return manifest;
}

const sleep = (/** @type {number} */ ms, /** @type {AbortSignal} */ signal) => new Promise((done) => {
  const timer = setTimeout(done, ms);
  signal.addEventListener('abort', () => { clearTimeout(timer); done(undefined); }, { once: true });
});

/** A live DASH channel played through MediaSource. */
export class DashPlayer {
  /**
   * @param {HTMLVideoElement} video
   * @param {string} url
   * @param {{onError?: (err: unknown) => void, onFirstAppend?: () => void, onAnswer?: () => void}} [opts]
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
    /** @type {string|null} */
    this.objectUrl = null;
    /** @type {{id: string, mime: string, sb: SourceBuffer, last: number, misses: number}[]} */
    this.streams = [];
    this.placed = false;
    // What js/playback.js hangs here: the pictures the channel is sent in
    // that this browser plays, and whether each segment came in its time.
    /** @type {(variants: import('./quality.js').Variant[]) => void} */
    this.onPictures = () => {};
    /** @type {(inTime: boolean, stream: { kind: string, mime: string }, bytes: number, seconds: number) => void} */
    this.onPace = () => {};
    this.picture = '';      // the picture track asked for, by its id
    /** @type {DashTrack[]} */
    this.pictures = [];
  }

  /** Another size of the picture, from the next segment on. */
  choosePicture(/** @type {string} */ id) { this.picture = id; }

  /** Runs until destroy(); what stops it is told to onError. */
  async start() {
    try {
      await this.run();
    } catch (err) {
      if (this.destroyed || /** @type {{name?: string}} */ (err)?.name === 'AbortError') return;
      console.warn('[iptv] DASH playback failed', err);
      this.onError(err);
    }
  }

  async run() {
    const signal = this.ctrl.signal;
    const Source = mse();
    const ms = this.ms = newMediaSource(this.video);
    const opened = new Promise((done) => ms.addEventListener('sourceopen', done, { once: true }));
    this.objectUrl = attachMediaSource(this.video, ms);
    let manifest = await loadMpd(this.url, signal);
    this.onAnswer();
    await opened;
    // A channel just started names no segment yet: asked again for a while.
    for (let i = 0; i < 5 && !trackOf(manifest, 'video') && !this.destroyed; i++) {
      await sleep(2000, signal);
      manifest = await loadMpd(this.url, signal);
    }
    const plays = (/** @type {string} */ mime) => Boolean(Source?.isTypeSupported(mime));
    this.pictures = manifest.tracks.filter((t) => t.kind === 'video' && t.segments.length && plays(t.mime));
    this.onPictures(this.pictures.map((t) => ({ id: t.id, width: t.width, height: t.height, fps: t.fps, bitrate: t.bandwidth })));
    const chosen = ['video', 'audio'].map((kind) => trackOf(manifest, kind, { id: kind === 'video' ? this.picture : '', plays })).filter((t) => t !== null);
    if (chosen[0]?.kind !== 'video') throw new Error('the manifest names no picture this browser plays');
    // Every buffer before the first byte: a MediaSource that has been
    // given data takes no more of them.
    for (const track of chosen) this.streams.push({ id: track.id, mime: track.mime, sb: ms.addSourceBuffer(track.mime), last: joinKey(track, manifest.delay), misses: 0 });
    for (const [i, track] of chosen.entries()) await appendOnce(this.streams[i].sb, /** @type {Uint8Array} */ (await this.bytes(track.init, true)));
    while (!this.destroyed) {
      await this.feed(manifest);
      await sleep(Math.max(1000, Math.min(10000, (manifest.refresh || 2) * 1000)), signal);
      if (this.destroyed) return;
      manifest = await loadMpd(this.url, signal);
    }
  }

  /**
   * A segment's bytes, or null when the server does not have it.
   * @param {string} url
   * @param {boolean} [needed] an initialisation section: its absence is the end
   */
  async bytes(url, needed = false) {
    const res = await fetch(url, { signal: this.ctrl.signal, credentials: 'omit' });
    if (!res.ok && needed) throw Object.assign(new Error(`HTTP ${res.status}`), { status: res.status });
    return res.ok ? new Uint8Array(await res.arrayBuffer()) : null;
  }

  /**
   * The picture's buffer turned to the size asked for: its initialisation
   * section goes in before its first segment, and the segments go on from
   * the same key, which the sizes of one picture share.
   */
  async turn() {
    const stream = this.streams.find((s) => this.pictures.some((t) => t.id === s.id));
    const track = this.pictures.find((t) => t.id === this.picture);
    if (!stream || !track || stream.id === track.id) return;
    const init = await this.bytes(track.init);
    if (!init || this.destroyed) return;
    if (track.mime !== stream.mime) stream.sb.changeType(track.mime);
    await this.append(stream.sb, init);
    stream.id = track.id;
    stream.mime = track.mime;
  }

  /** The manifest's new segments into the buffers, the picture's and the sound's in the order of their times. */
  async feed(/** @type {Manifest} */ manifest) {
    await this.turn();
    const waiting = this.streams.flatMap((stream) => {
      const track = manifest.tracks.find((t) => t.id === stream.id);
      return (track ? track.segments.filter((s) => s.key > stream.last) : []).map((segment) => ({ stream, segment }));
    }).sort((a, b) => a.segment.start - b.segment.start);
    const stuck = new Set();
    for (const { stream, segment } of waiting) {
      if (this.destroyed) return;
      if (stuck.has(stream)) continue;
      const asked = performance.now();
      const data = await this.bytes(segment.url);
      if (!data) {
        // Not there yet (a manifest that counts by the clock runs a
        // little ahead of its server): asked again on the next round.
        if (++stream.misses < SEGMENT_TRIES) { stuck.add(stream); continue; }
        stream.misses = 0;
        stream.last = segment.key;
        continue;
      }
      stream.misses = 0;
      await this.append(stream.sb, data);
      stream.last = segment.key;
      this.place();
      this.onPace(performance.now() - asked < segment.duration * 1000, { kind: stream.mime.slice(0, 5), mime: stream.mime }, data.length, segment.duration);
    }
    const behind = this.video.currentTime - KEEP_BEHIND;
    for (const { sb } of this.streams) {
      const held = timeRanges(sb);
      if (held && held.start(0) < behind - 10) await removeNow(sb, 0, behind);
    }
  }

  /** A segment appended; a full buffer is emptied of what has been played, once. */
  async append(/** @type {SourceBuffer} */ sb, /** @type {Uint8Array} */ data) {
    try {
      await appendOnce(sb, data);
    } catch (err) {
      if (/** @type {{name?: string}} */ (err)?.name !== 'QuotaExceededError') throw err;
      await removeNow(sb, 0, this.video.currentTime - 5);
      await appendOnce(sb, data);
    }
  }

  /**
   * The picture set to where the buffers begin, once they have a moment in
   * common: a live manifest's times count from the day the channel was
   * started, and the element waits at zero. One segment of each is not
   * always enough: a broadcaster's sound ran a segment ahead of its picture
   * (LA7 Cinema, measured), and with nothing held in both the element has
   * nowhere to seek to and drops the seek without a word. The channel then
   * loaded for ever and stood at zero.
   */
  place() {
    if (this.placed) return;
    const held = this.streams.map(({ sb }) => timeRanges(sb));
    if (held.some((ranges) => !ranges)) return;
    const from = Math.max(...held.map((ranges) => /** @type {TimeRanges} */ (ranges).start(0))) + 0.01;
    const to = Math.min(...held.map((ranges) => /** @type {TimeRanges} */ (ranges).end(/** @type {TimeRanges} */ (ranges).length - 1)));
    if (from >= to) return;
    this.placed = true;
    this.video.currentTime = from;
    this.onFirstAppend();
  }

  destroy() {
    this.destroyed = true;
    this.ctrl.abort();
    try { if (this.ms && this.ms.readyState === 'open') this.ms.endOfStream(); } catch { /* already closed */ }
    if (this.objectUrl) { URL.revokeObjectURL(this.objectUrl); this.objectUrl = null; }
    this.ms = null;
  }
}
