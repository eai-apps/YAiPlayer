// @ts-check
// Recording a live channel to the browser's own storage.
//
// A recording is the channel's stream as the provider sends it, written to
// the origin private file system (OPFS) of the extension: MPEG-TS as it
// comes for a TS channel, the segments one after another for an HLS one.
// Nothing is re-encoded, so a recording takes no more processor than
// watching does, and the file plays in VLC or any other player as it is.
//
// The stream is written in parts of a few megabytes, each closed as soon as
// it is full or ten seconds old: an open file is committed only when it is
// closed, and a tab that crashes or is closed mid-recording keeps all but
// the last few seconds. The parts of a recording, read in order, are the
// file; Save hands them to the browser as one Blob, which stays on disk.
//
// A recording of the channel on screen shares the player's connection
// (js/streamhub.js): an account that allows one connection can record
// what it shows. A connection that drops is opened again — with a new
// address where the source gives one per connection (Stalker) — until the
// recording's end; the gap is a jump in the file, which players step over.
//
// The list of recordings, and the ones planned, is in storage.local under
// "recordings", one entry each. It is the computer's own and never synced:
// the files are here, and a plan is carried out by an open player here
// (background.js opens one when a plan falls due with none open).
// Every change goes through a lock, since several tabs may hold the list.
// A recording is made by one tab only: it holds a lock of its own for the
// recording while it runs, and a tab that finds the lock taken leaves it
// be. One whose tab went away is marked incomplete by the next to open.
//
// Asked for in Settings, a recording is compressed behind the writing
// (js/compress.js): each part is read back, its picture encoded again and
// the part deleted, and the compressed parts (.cpart) are the file then, an
// MP4. The same course lays the picture into an MP4 as it was sent. What a closed tab left uncompressed is taken up by the next player.

import { api } from './browser.js';
import { tap } from './streamhub.js';
import { Compressor } from './compress.js';
import { nameTags } from './streamfacts.js';
import { lent } from './appcodec.js';
import { SoundJoiner } from './hlssound.js';
import { loadMpd, trackOf, joinKey } from './dash.js';

const KEY = 'recordings';
const PART_BYTES = 4 * 1024 * 1024;
const PART_MS = 10000;
// A connection that keeps failing is given up after this many tries in a
// row, a minute or so of them at the longest pause.
const MAX_FAILURES = 30;
// A recording with no end is stopped after this, so that a forgotten one
// does not fill the disk.
export const OPEN_ENDED_MS = 6 * 3600e3;
// A planned recording starts this much before the programme and ends this
// much after it: the guide's times are seldom to the minute.
export const PAD_BEFORE_MS = 60e3;
export const PAD_AFTER_MS = 3 * 60e3;

const sleep = (ms, signal) => new Promise((resolve) => {
  const timer = setTimeout(resolve, ms);
  signal?.addEventListener('abort', () => { clearTimeout(timer); resolve(); }, { once: true });
});

/* ------------------------------------------------------------- the list */

/** Whether this browser can keep recordings: OPFS with writable files. */
export async function recordingSupported() {
  try {
    const root = await navigator.storage.getDirectory();
    return typeof root.getDirectoryHandle === 'function' && 'createWritable' in FileSystemFileHandle.prototype;
  } catch {
    return false;
  }
}

export async function loadRecordings() {
  const data = await api.storage.local.get(KEY);
  return Array.isArray(data[KEY]) ? data[KEY] : [];
}

/** The list changed under the lock: fn gets the list and returns the new one. */
export async function changeRecordings(fn) {
  const run = async () => {
    const list = await loadRecordings();
    const next = await fn(list.slice());
    if (next) await api.storage.local.set({ [KEY]: next });
    return next || list;
  };
  return navigator.locks ? navigator.locks.request('yai-recordings', run) : run();
}

export const patchRecording = (id, patch) => changeRecordings((list) => list.map((r) => (r.id === id ? { ...r, ...patch } : r)));

export function watchRecordings(onChange) {
  api.storage.onChanged.addListener((changes, area) => {
    if (area === 'local' && changes[KEY]) onChange(changes[KEY].newValue || []);
  });
}

export const newRecordingId = () => `r${Date.now().toString(36)}${Math.random().toString(36).slice(2, 6)}`;

/* -------------------------------------------------------------- the files */

async function folder(id, create = false) {
  const root = await navigator.storage.getDirectory();
  const all = await root.getDirectoryHandle('recordings', { create: true });
  return all.getDirectoryHandle(id, { create });
}

const partName = (index, ext = 'part') => `${String(index).padStart(6, '0')}.${ext}`;

async function writePart(id, index, chunks, ext = 'part') {
  const dir = await folder(id, true);
  const handle = await dir.getFileHandle(partName(index, ext), { create: true });
  const writable = await handle.createWritable();
  try {
    for (const chunk of chunks) await writable.write(chunk);
    await writable.close();
  } catch (err) {
    await writable.abort().catch(() => {});
    throw err;
  }
}

/** A recording's parts of one kind, in order: the stream's ('part') or the compressed ones ('cpart'). */
async function partsOf(id, ext) {
  const dir = await folder(id);
  /** @type {[string, FileSystemFileHandle][]} */
  const parts = [];
  for await (const [name, handle] of dir.entries()) {
    if (handle instanceof FileSystemFileHandle && name.endsWith(`.${ext}`)) parts.push([name, handle]);
  }
  return parts.sort((a, b) => (a[0] < b[0] ? -1 : 1));
}

/** The recording as one Blob: its parts, in order, read from disk as needed. */
export async function recordingBlob(id, type = 'video/mp2t') {
  // A compressed recording is its compressed parts.
  let parts = await partsOf(id, 'cpart');
  if (!parts.length) parts = await partsOf(id, 'part');
  const files = await Promise.all(parts.map(([, handle]) => handle.getFile()));
  return new Blob(files, { type });
}

export async function deleteRecordingFiles(id) {
  try {
    const root = await navigator.storage.getDirectory();
    const all = await root.getDirectoryHandle('recordings', { create: true });
    await all.removeEntry(id, { recursive: true });
  } catch (err) {
    if (err?.name !== 'NotFoundError') throw err;
  }
}

/**
 * "Yle TV1 – Uutiset – 2026-11-03 20.00.ts": the channel, the programme and
 * its time, with nothing a file system refuses, so that a folder has a
 * channel's recordings together and a programme's in the order of their
 * days. After them in brackets what the settings ask to be told of the file
 * itself: "… 20.00 [H264 AAC 1080p50].ts" (js/streamfacts.js).
 * @param {any} entry @param {import('./streamfacts.js').Facts} [facts] @param {any} [asked] the settings
 */
export function recordingFileName(entry, facts = {}, asked = {}) {
  // A plan starts a minute ahead of its programme, whose own time is the
  // one looked for; one begun in the middle has the time it was begun.
  const d = new Date(Math.max(entry.startedAt || entry.start || 0, entry.programme?.start || 0) || Date.now());
  const p = (n) => String(n).padStart(2, '0');
  const when = `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}.${p(d.getMinutes())}`;
  const channel = entry.channel?.displayName || entry.channel?.n;
  // Without programme data a recording's title is its channel's name (js/recordingsui.js).
  const title = channel && (entry.programme === null || entry.title === channel) ? '' : entry.title;
  const name = [channel, title].filter(Boolean).join(' – ');
  const safe = name.replace(/[\\/:*?"<>|\u0000-\u001f]+/g, ' ').replace(/\s+/g, ' ').trim().slice(0, 120).trim() || 'YAiPlayer';
  const tags = nameTags(facts, asked);
  return `${safe} – ${when}${tags ? ` [${tags}]` : ''}.${entry.ext || 'ts'}`;
}

/* ------------------------------------------------------------------ HLS */

/**
 * An HLS playlist read: a master's variants, or a media playlist's
 * segments with their sequence numbers, its initialisation section and
 * whether it has ended.
 */
export function parseHlsPlaylist(text, base) {
  const lines = String(text || '').split(/\r?\n/).map((l) => l.trim());
  const abs = (uri) => { try { return new URL(uri, base).href; } catch { return uri; } };
  /** @type {{variants: {bandwidth: number, pixels: number, audio: string, uri: string}[], audio: {group: string, uri: string|null, chosen: boolean}[], segments: {uri: string, seq: number, key: {uri: string, iv: string}|null}[], target: number, map: string|null, ended: boolean}} */
  const out = { variants: [], audio: [], segments: [], target: 6, map: null, ended: false };
  let sequence = 0;
  let pendingVariant = null;
  let segmentSeen = false;
  /** @type {{uri: string, iv: string}|null} */
  let key = null;
  for (const line of lines) {
    if (!line) continue;
    if (line.startsWith('#EXT-X-STREAM-INF:')) {
      const size = /[:,]RESOLUTION=(\d+)x(\d+)/i.exec(line);
      pendingVariant = { bandwidth: Number(/BANDWIDTH=(\d+)/i.exec(line)?.[1]) || 0, pixels: size ? Number(size[1]) * Number(size[2]) : 0, audio: /[:,]AUDIO="([^"]+)"/.exec(line)?.[1] || '' };
    } else if (line.startsWith('#EXT-X-MEDIA:') && /[:,]TYPE=AUDIO(,|$)/.test(line)) {
      // The sound as a rendition of its own; one without an address is
      // in the variant's own segments.
      const uri = /[:,]URI="([^"]+)"/.exec(line)?.[1];
      out.audio.push({ group: /[:,]GROUP-ID="([^"]+)"/.exec(line)?.[1] || '', uri: uri ? abs(uri) : null, chosen: /[:,]DEFAULT=YES(,|$)/.test(line) });
    } else if (line.startsWith('#EXT-X-TARGETDURATION:')) {
      out.target = Number(line.slice(22)) || 6;
    } else if (line.startsWith('#EXT-X-MEDIA-SEQUENCE:')) {
      sequence = Number(line.slice(22)) || 0;
    } else if (line.startsWith('#EXT-X-MAP:')) {
      const uri = /URI="([^"]+)"/i.exec(line)?.[1];
      if (uri) out.map = abs(uri);
    } else if (line.startsWith('#EXT-X-KEY:')) {
      // The segments that follow are whole files enciphered with a key
      // the playlist names (AES-128); any other method is not read here.
      const uri = /[:,]URI="([^"]+)"/.exec(line)?.[1];
      key = /[:,]METHOD=AES-128(,|$)/.test(line) && uri ? { uri: abs(uri), iv: /[:,]IV=0x([0-9a-f]{32})/i.exec(line)?.[1] || '' } : null;
    } else if (line.startsWith('#EXT-X-ENDLIST')) {
      out.ended = true;
    } else if (line.startsWith('#EXTINF:')) {
      segmentSeen = true;
    } else if (!line.startsWith('#')) {
      if (pendingVariant) { out.variants.push({ ...pendingVariant, uri: abs(line) }); pendingVariant = null; }
      else if (segmentSeen) { out.segments.push({ uri: abs(line), seq: sequence++, key }); segmentSeen = false; }
    }
  }
  // The largest picture first, the bit rate between two of a size: a 4K
  // channel said one bit a second more of its 1440p than of its 2160p, and
  // was recorded in 1440p. Where one names no size, the bit rate decides.
  const sized = out.variants.every((v) => v.pixels > 0);
  out.variants.sort((a, b) => (sized ? b.pixels - a.pixels : 0) || b.bandwidth - a.bandwidth);
  return out;
}

/**
 * The playlist of a variant's sound when it comes apart from the picture:
 * the rendition its group marks as the default, or the group's first.
 * @param {ReturnType<typeof parseHlsPlaylist>} master
 * @param {{audio: string}} variant
 * @returns {string|null}
 */
export function soundOf(master, variant) {
  const group = master.audio.filter((a) => variant.audio && a.group === variant.audio);
  return (group.find((a) => a.chosen) || group[0])?.uri || null;
}

// How many of a live playlist's newest segments a recording begins with.
const LIVE_JOIN = 3;

/**
 * The segments of a playlist not yet read. The first reading of a live
 * playlist takes its newest few alone: a channel that can be wound back
 * lists hours of what was (three and four on a national broadcaster's),
 * and a recording is of what is sent from now on, not gigabytes of the
 * afternoon first. A playlist that has ended is a whole programme and is
 * read from its start. A sequence that starts again from below is a new
 * stream, joined the same way.
 * @param {ReturnType<typeof parseHlsPlaylist>} list
 * @param {{last: number|null}} seen
 */
export function freshSegments(list, seen) {
  const newest = list.segments.length ? list.segments[list.segments.length - 1].seq : -1;
  if (seen.last === null || newest < seen.last) seen.last = list.ended ? -1 : newest - LIVE_JOIN;
  const last = seen.last;
  return list.segments.filter((s) => s.seq > last);
}

const looksHls = (url, type = '') => /\.m3u8?($|\?)/i.test(url) || /mpegurl/i.test(type);
const looksDash = (url, type = '') => /\.mpd($|\?)/i.test(url) || /dash\+xml/i.test(type);

/** What an address gives, or null when the server does not have it. */
async function bytesOf(address, signal) {
  const res = await fetch(address, { signal, credentials: 'omit' });
  return res.ok ? new Uint8Array(await res.arrayBuffer()) : null;
}

/* ------------------------------------------------------------ recording */

class Job {
  /**
   * @param {object} entry
   * @param {{ key: string, openUrl: () => Promise<string>, fallbackUrl?: string, onProgress: (job: Job) => void }} how
   */
  constructor(entry, { key, openUrl, fallbackUrl, onProgress }) {
    this.entry = entry;
    this.id = entry.id;
    this.key = key;
    this.openUrl = openUrl;
    this.fallbackUrl = fallbackUrl || null;
    this.onProgress = onProgress;
    this.ctrl = new AbortController();
    this.chunks = [];
    this.chunkBytes = 0;
    this.bytes = 0;
    this.parts = 0;
    this.written = 0;            // parts on the disk
    /** @type {Compressor|null} */
    this.comp = null;
    this.pump = Promise.resolve();
    this.partAt = Date.now();
    this.writing = Promise.resolve();
    this.error = null;
    this.ext = 'ts';
    this.stopped = false;
    this.finishedBy = null;      // 'user' | 'end' | 'error'
    this.dash = false;           // the channel is a DASH manifest (readTs)
    /** @type {(() => void)|null} the shared connection's tap, closed on stop */
    this.closeTap = null;
  }

  add(chunk) {
    if (this.stopped) return;
    this.chunks.push(chunk);
    this.chunkBytes += chunk.byteLength;
    this.bytes += chunk.byteLength;
    if (this.chunkBytes >= PART_BYTES || Date.now() - this.partAt >= PART_MS) this.flush();
  }

  flush() {
    if (!this.chunks.length) return this.writing;
    const chunks = this.chunks;
    const index = this.parts++;
    this.chunks = [];
    this.chunkBytes = 0;
    this.partAt = Date.now();
    this.writing = this.writing.then(() => writePart(this.id, index, chunks)).then(() => {
      this.written = index + 1;
      this.onProgress?.(this);
    }, (err) => {
      // A full disk ends the recording; what was written stays.
      console.warn('[iptv] writing the recording failed', err);
      this.error = err;
      this.stop('error');
    });
    return this.writing;
  }

  stop(by = 'user') {
    if (this.stopped) return;
    this.stopped = true;
    this.finishedBy = by;
    this.ctrl.abort();
    if (this.closeTap) this.closeTap();
  }
}

/**
 * The recordings this tab is making. onChange(job) is called when one
 * starts, writes a part and ends.
 */
export class Recorder {
  /** @param {{onChange?: (job: object) => void}} [options] */
  constructor({ onChange = () => {} } = {}) {
    this.jobs = new Map();
    /** @type {Map<string, Compressor>} the recordings this tab is compressing */
    this.compressing = new Map();
    this.onChange = onChange;
  }

  isRecording(id) { return this.jobs.has(id); }

  /** The recording of a channel, if this tab is making one: by the hub key. */
  jobFor(key) { return [...this.jobs.values()].find((j) => j.key === key) || null; }

  /**
   * Starts a recording entry already in the list. False when another tab
   * is making it.
   * @param {object} entry the list's entry, with id and stop (or null)
   * @param {{ key: string, openUrl: () => Promise<string>, fallbackUrl?: string }} how
   */
  start(entry, how) {
    if (this.jobs.has(entry.id)) return Promise.resolve(true);
    const job = new Job(entry, { ...how, onProgress: (j) => this.progress(j) });
    if (!navigator.locks) { this.run(job); return Promise.resolve(true); }
    return new Promise((resolve) => {
      navigator.locks.request(`yai-rec:${entry.id}`, { ifAvailable: true }, async (lock) => {
        if (!lock) { resolve(false); return; }
        resolve(true);
        await this.run(job);
      });
    });
  }

  stop(id) {
    const job = this.jobs.get(id);
    if (job) job.stop('user');
  }

  /** Every recording this tab makes, stopped — the page is going. */
  stopAll() { for (const job of this.jobs.values()) job.stop('user'); }

  async progress(job) {
    this.feed(job);
    // Once compressing has begun, its own note of each part says the size.
    if (!job.comp?.s.started) await patchRecording(job.id, { bytes: job.bytes, ext: job.ext });
    this.onChange(job);
  }

  /**
   * A compressor for a recording, its state kept in the list after every
   * part: the size is what is compressed and what of the stream is left.
   * @param {object} entry @param {() => number} total the stream's bytes so far
   */
  compressor(entry, total) {
    const { format, quality } = entry.comp;
    const comp = new Compressor({
      format, quality, saved: entry.comp.s || null, app: lent(),
      io: {
        read: async (index) => new Uint8Array(await (await (await (await folder(entry.id)).getFileHandle(partName(index))).getFile()).arrayBuffer()),
        write: (index, chunks) => writePart(entry.id, index, chunks, 'cpart'),
        remove: async (index) => (await folder(entry.id)).removeEntry(partName(index)),
      },
      onProgress: (s) => patchRecording(entry.id, {
        comp: { format, quality, state: 'running', s, total: total() },
        ...(s.started ? { bytes: total() - s.raw + s.bytes } : {}),
      }),
    });
    this.compressing.set(entry.id, comp);
    return comp;
  }

  /** The parts written since the last time, compressed one after another. */
  feed(job) {
    if (!job.entry.comp?.format || job.ext !== 'ts' || job.comp?.over) return;
    const comp = job.comp ||= this.compressor(job.entry, () => job.bytes);
    job.pump = job.pump.then(() => comp.through(job.written)).catch((err) => this.failed(comp, err));
  }

  failed(comp, err) {
    console.warn('[iptv] compressing the recording failed', err);
    comp.fatal ||= err instanceof Error ? err : new Error(String(err));
    comp.close();
  }

  /**
   * The end of a compressing: what the list is told. Done, it is an MP4;
   * kept, the stream stays as it was sent; stopped or failed, the state
   * stays for the next player to go on from.
   */
  async conclude(id, comp, total, count) {
    const done = await comp.finish(count).catch((err) => { this.failed(comp, err); return false; });
    this.compressing.delete(id);
    const { format, quality } = comp;
    if (done) return { ext: 'mp4', bytes: comp.s.bytes, comp: { format, quality, state: 'done', total } };
    if (comp.kept) return { comp: { format, quality, state: 'kept', reason: comp.kept } };
    return {};
  }

  /**
   * A finished recording compressed, or one a closed tab left gone on
   * with. False when another tab has it.
   * @param {object} entry the list's entry, with comp: { format, quality, s? }
   */
  compress(entry) {
    if (this.compressing.has(entry.id) || this.jobs.has(entry.id)) return Promise.resolve(false);
    const work = () => this.compressParts(entry).catch((err) => {
      // The recording's files are not there to read: nothing to go on with.
      console.warn('[iptv] compressing the recording could not start', err);
      this.compressing.delete(entry.id);
    });
    if (!navigator.locks) { work(); return Promise.resolve(true); }
    return new Promise((resolve) => {
      navigator.locks.request(`yai-rec:${entry.id}`, { ifAvailable: true }, async (lock) => {
        resolve(Boolean(lock));
        if (lock) await work();
      });
    });
  }

  async compressParts(entry) {
    {
      const parts = await partsOf(entry.id, 'part');
      const sizes = await Promise.all(parts.map(([, handle]) => handle.getFile().then((f) => f.size)));
      const total = (entry.comp.s?.raw || 0) + sizes.reduce((a, b) => a + b, 0);
      const comp = this.compressor(entry, () => total);
      await patchRecording(entry.id, { comp: { ...entry.comp, state: 'running', total } });
      this.onChange(entry);
      // The parts are numbered from nought with none missing but those
      // compressed already, which a tab closed at the wrong moment may
      // have left undeleted.
      let count = comp.s.next;
      try {
        for (const [name] of parts) {
          const index = parseInt(name, 10);
          if (index < comp.s.next) await (await folder(entry.id)).removeEntry(name);
          else count = Math.max(count, index + 1);
        }
        await comp.through(count);
      } catch (err) {
        this.failed(comp, err);
      }
      await patchRecording(entry.id, await this.conclude(entry.id, comp, total, count));
      this.onChange(entry);
    }
  }

  /** A compressing stopped: its recording is being deleted, or the page is going. */
  stopCompressing(id) {
    this.compressing.get(id)?.stop();
    this.compressing.delete(id);
  }

  async run(job) {
    this.jobs.set(job.id, job);
    const startedAt = Date.now();
    await patchRecording(job.id, { state: 'recording', startedAt, bytes: 0, reason: null, comp: job.entry.comp || null });
    this.onChange(job);
    const stopAt = job.entry.stop || startedAt + OPEN_ENDED_MS;
    const timer = setTimeout(() => job.stop('end'), Math.max(0, stopAt - Date.now()));
    let failures = 0;
    // TS through the shared connection first; the address tells when the
    // channel is HLS or DASH (readTs).
    let mode = 'ts';
    let hlsUrl = null;
    while (!job.stopped && Date.now() < stopAt) {
      const before = job.bytes;
      try {
        if (mode === 'ts') {
          const switched = await this.readTs(job);
          if (switched) { mode = job.dash ? 'dash' : 'hls'; hlsUrl = switched; continue; }
        } else if (mode === 'dash') {
          await this.readDash(job, hlsUrl || (await job.openUrl()), stopAt);
        } else {
          await this.readHls(job, hlsUrl || (await job.openUrl()), stopAt);
        }
      } catch (err) {
        if (err?.name !== 'AbortError') {
          job.lastError = err?.message || String(err);
          console.warn('[iptv] the recording\'s connection failed', err);
          // An Xtream channel the server will not give as TS may still
          // come as HLS, as the player falls back to it.
          if (mode === 'ts' && err?.status && job.fallbackUrl && failures >= 1) { mode = 'hls'; hlsUrl = job.fallbackUrl; }
          // A source's address may be good for one connection: asked again.
          else if (mode === 'hls' && hlsUrl !== job.fallbackUrl) hlsUrl = null;
        }
      }
      if (job.stopped || Date.now() >= stopAt) break;
      failures = job.bytes > before ? 0 : failures + 1;
      if (failures >= MAX_FAILURES) { job.stop('error'); break; }
      await sleep(Math.min(15000, 1000 * 2 ** Math.min(failures, 4)), job.ctrl.signal);
    }
    clearTimeout(timer);
    if (!job.stopped) job.stop('end');
    await job.flush();
    await job.writing;
    this.jobs.delete(job.id);
    const state = job.bytes === 0 ? 'failed' : job.finishedBy === 'error' ? 'partial' : 'done';
    const reason = job.error ? (job.error.name === 'QuotaExceededError' ? 'quota' : job.error.message) : state === 'failed' ? job.lastError || null : null;
    const comp = job.comp;
    // The recording is over, and is said to be at once: a computer that
    // fell behind compresses on after that (the list said "Recording…"
    // until it had caught up, half a minute with AV1 in Firefox).
    const shown = comp?.s.started ? job.bytes - comp.s.raw + comp.s.bytes : job.bytes;
    await patchRecording(job.id, {
      state, bytes: shown, ext: job.ext, endedAt: Date.now(), reason,
      // Asked for and not possible: the channel is not a transport stream.
      ...(job.entry.comp && !comp && job.bytes ? { comp: { ...job.entry.comp, state: 'kept', reason: 'format' } } : {}),
    });
    this.onChange(job);
    if (!comp) return;
    await job.pump;
    await patchRecording(job.id, await this.conclude(job.id, comp, job.bytes, job.written));
    this.onChange(job);
  }

  /**
   * One connection's worth of a TS stream, through the shared connection.
   * Resolves when it ends; with an address when the stream is HLS after all.
   */
  async readTs(job) {
    let ended;
    const done = new Promise((resolve) => { ended = resolve; });
    const handle = await tap(job.key, job.openUrl, {
      onData: (chunk) => job.add(chunk),
      onEnd: (err) => ended(err),
    });
    job.closeTap = handle.close;
    if (job.stopped) { handle.close(); return null; }
    job.dash = looksDash(handle.url, handle.head.type);
    if (job.dash || looksHls(handle.url, handle.head.type)) { handle.close(); return handle.url; }
    if (!handle.head.ok) {
      throw Object.assign(new Error(`HTTP ${handle.head.status}`), { status: handle.head.status });
    }
    const abort = new Promise((resolve) => job.ctrl.signal.addEventListener('abort', resolve, { once: true }));
    const err = await Promise.race([done, abort]);
    handle.close();
    job.closeTap = null;
    if (err) throw err;
    return null;
  }

  /**
   * A DASH channel (js/dash.js): the picture's best track and the sound's,
   * joined into one fragmented MP4 as an HLS channel's are, from a little
   * behind the newest segment on.
   */
  async readDash(job, url, stopAt) {
    const signal = job.ctrl.signal;
    const joiner = new SoundJoiner();
    /** @type {{id: string, last: number}|null} */
    let picture = null;
    /** @type {{id: string, last: number}|null} */
    let sound = null;
    while (!job.stopped && Date.now() < stopAt) {
      const manifest = await loadMpd(url, signal);
      const video = trackOf(manifest, 'video', { id: picture?.id });
      if (!video) throw new Error('the manifest names no picture');
      const audio = picture && !sound ? null : trackOf(manifest, 'audio', { id: sound?.id });
      if (!picture) {
        const init = await bytesOf(video.init, signal);
        if (!init) throw new Error('HTTP');
        const other = audio && await bytesOf(audio.init, signal);
        const joined = other && joiner.init(init, other);
        job.ext = 'mp4';
        job.add(joined || init);
        picture = { id: video.id, last: joinKey(video, manifest.delay) };
        if (audio && joined) sound = { id: audio.id, last: joinKey(audio, manifest.delay) };
      }
      const spoken = sound && audio ? audio.segments.filter((s) => s.key > /** @type {{last: number}} */ (sound).last) : [];
      for (const segment of video.segments) {
        if (segment.key <= picture.last || job.stopped) continue;
        const data = await bytesOf(segment.url, signal);
        // Not there yet: asked again when the manifest is.
        if (!data) break;
        job.add(data);
        picture.last = segment.key;
        // The sound up to this segment's end follows it.
        while (sound && spoken.length && spoken[0].start < segment.start + segment.duration) {
          const part = /** @type {import('./dash.js').DashSegment} */ (spoken.shift());
          const got = await bytesOf(part.url, signal);
          if (!got) { spoken.length = 0; break; }
          job.add(joiner.fragments(got));
          sound.last = part.key;
        }
      }
      await sleep(Math.max(1000, Math.min(10000, (manifest.refresh || 2) * 1000)), signal);
    }
  }

  /**
   * An HLS stream, segment by segment, until it ends or the recording
   * does. Sound that has a playlist of its own is read beside the picture
   * and joined to it (js/hlssound.js).
   */
  async readHls(job, url, stopAt) {
    const signal = job.ctrl.signal;
    const playlist = async (/** @type {string} */ address) => {
      const res = await fetch(address, { signal, cache: 'no-store', credentials: 'omit' });
      if (!res.ok) throw Object.assign(new Error(`HTTP ${res.status}`), { status: res.status });
      return parseHlsPlaylist(await res.text(), res.url || address);
    };
    const bytes = (/** @type {string} */ address) => bytesOf(address, signal);
    /** @type {Map<string, Promise<CryptoKey|null>>} */
    const keys = new Map();
    // A segment as it plays: one the playlist says is enciphered was
    // written as it came, and the recording opened in no player. Its
    // vector, when the playlist gives none, is its sequence number.
    const segment = async (/** @type {{uri: string, seq: number, key: {uri: string, iv: string}|null}} */ part) => {
      const data = await bytes(part.uri);
      if (!data || !part.key) return data;
      const { uri, iv } = part.key;
      if (!keys.has(uri)) keys.set(uri, bytes(uri).then((raw) => raw && crypto.subtle.importKey('raw', raw, 'AES-CBC', false, ['decrypt'])));
      const secret = await keys.get(uri);
      if (!secret) return null;
      const vector = new Uint8Array(16);
      if (iv) for (let i = 0; i < 16; i++) vector[i] = parseInt(iv.slice(2 * i, 2 * i + 2), 16);
      else new DataView(vector.buffer).setUint32(12, part.seq);
      return new Uint8Array(await crypto.subtle.decrypt({ name: 'AES-CBC', iv: vector }, secret, data));
    };
    const fresh = freshSegments;
    /** @type {{last: number|null}} */
    const picture = { last: null };
    /** @type {{last: number|null}} */
    const sound = { last: null };
    const joiner = new SoundJoiner();
    let mapped = false;
    let playlistUrl = url;
    /** @type {string|null} */
    let soundUrl = null;
    while (!job.stopped && Date.now() < stopAt) {
      const list = await playlist(playlistUrl);
      if (list.variants.length) { playlistUrl = list.variants[0].uri; soundUrl = soundOf(list, list.variants[0]); continue; }
      const voices = soundUrl ? await playlist(soundUrl) : null;
      if (list.map && !mapped) {
        const init = await bytes(list.map);
        if (!init) throw new Error('HTTP');
        const other = voices?.map ? await bytes(voices.map) : null;
        const joined = other && joiner.init(init, other);
        // Sound this cannot join to the picture is left out, as before.
        if (!joined) soundUrl = null;
        job.ext = 'mp4';
        job.add(joined || init);
        mapped = true;
      } else if (voices && Boolean(voices.map) !== Boolean(list.map)) {
        soundUrl = null;
      }
      const segments = fresh(list, picture);
      // The sound waits for its picture: each of the picture's new
      // segments takes its share of the sound's new ones, in order, so
      // that the two stay side by side however each playlist cuts its own.
      const spoken = soundUrl && voices && segments.length ? fresh(voices, sound) : [];
      for (let i = 0; i < segments.length && !job.stopped; i++) {
        const data = await segment(segments[i]);
        picture.last = segments[i].seq;
        const share = spoken.slice(Math.floor(i * spoken.length / segments.length), Math.floor((i + 1) * spoken.length / segments.length));
        const heard = [];
        for (const part of share) {
          const got = await segment(part);
          sound.last = part.seq;
          if (got) heard.push(got);
        }
        if (!data) continue;
        for (const chunk of soundUrl ? joiner.segment(data, heard) : [data]) job.add(chunk);
      }
      if (list.ended) return;
      await sleep(Math.max(1000, list.target * 500), signal);
    }
  }
}

/**
 * The recordings a tab that went away left marked as running: incomplete
 * now, unless a tab still holds the lock of one.
 */
export async function settleOrphans() {
  const held = new Set();
  if (navigator.locks?.query) {
    const { held: locks = [] } = await navigator.locks.query();
    for (const lock of locks) if (lock.name.startsWith('yai-rec:')) held.add(lock.name.slice(11));
  }
  return changeRecordings((list) => {
    let changed = false;
    const next = list.map((r) => {
      if (r.state !== 'recording' || held.has(r.id)) return r;
      changed = true;
      return { ...r, state: r.bytes ? 'partial' : 'failed', endedAt: r.endedAt || Date.now(), reason: r.reason || 'closed' };
    });
    return changed ? next : null;
  });
}
