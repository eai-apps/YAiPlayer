// Large catalogues do not fit localStorage; they live in IndexedDB.
var opening: Promise<IDBDatabase | null> | null = null;
function db(): Promise<IDBDatabase | null> {
  if (!opening) opening = new Promise(function (ok) {
    try {
      var r = indexedDB.open("yai-msx", 1);
      r.onupgradeneeded = function () { r.result.createObjectStore("kv"); };
      r.onsuccess = function () { ok(r.result); };
      r.onerror = r.onblocked = function () { ok(null); };
    } catch (e) { ok(null); }
  });
  return opening;
}
function run(mode: "readonly" | "readwrite", fn: (s: IDBObjectStore) => IDBRequest): Promise<any> {
  return db().then(function (d) {
    if (!d) return null;
    return new Promise(function (ok) {
      try {
        var q = fn(d.transaction("kv", mode).objectStore("kv"));
        q.onsuccess = function () { ok(q.result); };
        q.onerror = function () { ok(null); };
      } catch (e) { ok(null); }
    });
  });
}
export function dbGet(k: string): Promise<any> { return run("readonly", function (s) { return s.get(k); }); }
export function dbSet(k: string, v: any): Promise<any> { return run("readwrite", function (s) { return s.put(v, k); }); }
export function dbDel(k: string): Promise<any> { return run("readwrite", function (s) { return s["delete"](k); }); }
export function dbClear(): Promise<any> { return run("readwrite", function (s) { return s.clear(); }); }
