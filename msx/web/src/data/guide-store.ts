// The cut guide lives in its own database, one record per channel: a screen reads only the channels it shows.
import { Cutter, CutJob } from "./guide-cut";

export interface Meta { gen: number; at: number; url: string; from: number; to: number; count: number; map: { [k: string]: string } }
var opening: Promise<IDBDatabase | null> | null = null;
export function base(): Promise<IDBDatabase | null> {
  if (!opening) opening = new Promise(function (ok) {
    try {
      var r = indexedDB.open("yai-guide", 1);
      r.onupgradeneeded = function () { r.result.createObjectStore("p"); };
      r.onsuccess = function () { ok(r.result); };
      r.onerror = r.onblocked = function () { ok(null); };
    } catch (e) { ok(null); }
  });
  return opening;
}
function tx(fn: (s: IDBObjectStore) => void, write?: boolean): Promise<void> {
  return base().then(function (d) {
    return new Promise<void>(function (ok, bad) {
      if (!d) { bad(new Error("db")); return; }
      var t = d.transaction("p", write ? "readwrite" : "readonly");
      t.oncomplete = function () { ok(); };
      t.onabort = t.onerror = function () { bad(t.error || new Error("db")); };
      fn(t.objectStore("p"));
    });
  });
}
function key(src: string, gen: number, id: string, n: number | string): string { return "p|" + src + "|" + gen + "|" + id + "|" + n; }

export function readMeta(src: string): Promise<Meta | null> {
  var m: Meta | null = null;
  return tx(function (s) { var q = s.get("m|" + src); q.onsuccess = function () { m = q.result || null; }; }).then(function () { return m; }, function () { return null; });
}
export function readChannels(src: string, gen: number, ids: string[]): Promise<{ [id: string]: string }> {
  var out: { [id: string]: string } = {};
  return tx(function (s) {
    ids.forEach(function (id) {
      out[id] = "";
      var q = s.openCursor(IDBKeyRange.bound(key(src, gen, id, ""), key(src, gen, id, "~")));
      q.onsuccess = function () { var c = q.result; if (c) { out[id] += c.value; c["continue"](); } };
    });
  }).then(function () { return out; }, function () { return out; });
}
export function dropGuide(src: string, keep?: number): Promise<void> {
  return tx(function (s) {
    var a = "p|" + src + "|";
    if (keep) { s["delete"](IDBKeyRange.bound(a, a + keep + "|", false, true)); s["delete"](IDBKeyRange.bound(a + keep + "|~~", a + "~")); }
    else { s["delete"](IDBKeyRange.bound(a, a + "~")); s["delete"]("m|" + src); }
  }, true).then(undefined, function () { /* nothing stored */ });
}

export interface Order extends CutJob { src: string; urls: string[]; key: string }
type Packer = new () => any;

/** While a film or a channel plays, the guide stands still: a TV has no strength for both. */
var held = false, waiting: (() => void)[] = [];
export function holdWork(on: boolean): void { held = on; if (!on) { var w = waiting; waiting = []; w.forEach(function (f) { f(); }); } }
function gate(): Promise<void> { return held ? new Promise<void>(function (ok) { waiting.push(ok); }) : Promise.resolve(); }

/** Download → unpack → cut → store, all in small steps. */
export function runOrder(o: Order, Inflate: Packer, rest: number): Promise<Meta> {
  var gen = Date.now(), cut = new Cutter(o), part = 0, dec: any = new TextDecoder("utf-8"), inf: any = null, first = true;
  var queue: Uint8Array[] = [];
  function feed(b: Uint8Array): void {
    if (first && b.length > 1) {
      first = false;
      if (b[0] === 0x1f && b[1] === 0x8b) { inf = new Inflate(); inf.onData = function (x: Uint8Array) { queue.push(x); }; }
    }
    if (inf) { if (!inf.ended) { inf.push(b, false); if (inf.err) throw new Error("gzip"); } } else queue.push(b);
  }
  function drain(): Promise<void> {
    var x = queue.shift();
    if (!x) return Promise.resolve();
    cut.push(dec.decode(x, { stream: true }));
    var next = cut.size > 4e6 ? flush() : Promise.resolve();
    return next.then(gate).then(function () { return rest ? new Promise<void>(function (ok) { setTimeout(ok, rest); }) : undefined; }).then(drain);
  }
  function flush(): Promise<void> {
    var data = cut.out, ids = Object.keys(data), n = part++;
    cut.out = {}; cut.size = 0;
    var i = 0;
    var some = function (): Promise<void> {
      if (i >= ids.length) return Promise.resolve();
      var now = ids.slice(i, i += 200);
      return tx(function (s) { now.forEach(function (id) { s.put(data[id], key(o.src, gen, id, ("00" + n).slice(-3))); }); }, true).then(some);
    };
    return some();
  }
  function load(i: number): Promise<any> {
    return fetch(o.urls[i]).then(function (r) { if (!r.ok) throw new Error("http " + r.status); return r; })["catch"](function (e) { if (i + 1 < o.urls.length) return load(i + 1); throw e; });
  }
  return gate().then(function () { return load(0); }).then(function (r: any): Promise<void> {
    if (!r.body || !r.body.getReader) return r.arrayBuffer().then(function (b: ArrayBuffer) {
      var all = new Uint8Array(b), at = 0;
      var step = function (): Promise<void> { if (at >= all.length) return Promise.resolve(); feed(all.subarray(at, at += 131072)); return drain().then(step); };
      return step();
    });
    var rd = r.body.getReader();
    var pull = function (): Promise<void> { return rd.read().then(function (x: any) { if (x.done) return; feed(x.value); return drain().then(pull); }); };
    return pull();
  }).then(flush).then(function () {
    if (!cut.count) throw new Error("empty");
    var m: Meta = { gen: gen, at: Date.now(), url: o.key, from: o.from, to: o.to, count: cut.count, map: cut.map };
    return tx(function (s) { s.put(m, "m|" + o.src); }, true).then(function () { return dropGuide(o.src, gen); }).then(function () { return m; });
  });
}
