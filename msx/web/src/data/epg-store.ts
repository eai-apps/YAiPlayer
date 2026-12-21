import { XmltvProgramme, clipWindow } from "./xmltv";

var memory: { [ch: string]: XmltvProgramme[] } = {};

function openDb(): Promise<IDBDatabase | null> {
  return new Promise(function (resolve) {
    try {
      if (!window.indexedDB) { resolve(null); return; }
      var req = indexedDB.open("yai_epg", 1);
      req.onupgradeneeded = function () {
        var db = req.result;
        if (!db.objectStoreNames.contains("prog")) db.createObjectStore("prog");
      };
      req.onsuccess = function () { resolve(req.result); };
      req.onerror = function () { resolve(null); };
    } catch (e) {
      resolve(null);
    }
  });
}

export function epgPut(list: XmltvProgramme[], tzShiftMin: number): Promise<void> {
  var clipped = clipWindow(list, Date.now(), tzShiftMin);
  memory = {};
  for (var i = 0; i < clipped.length; i++) {
    var p = clipped[i];
    if (!memory[p.channel]) memory[p.channel] = [];
    memory[p.channel].push(p);
  }
  return openDb().then(function (db) {
    if (!db) return;
    return new Promise<void>(function (resolve) {
      try {
        var tx = db.transaction("prog", "readwrite");
        tx.objectStore("prog").put(memory, "all");
        tx.oncomplete = function () { resolve(); };
        tx.onerror = function () { resolve(); };
      } catch (e) { resolve(); }
    });
  });
}

export function epgLoad(): Promise<void> {
  return openDb().then(function (db) {
    if (!db) return;
    return new Promise<void>(function (resolve) {
      try {
        var tx = db.transaction("prog", "readonly");
        var req = tx.objectStore("prog").get("all");
        req.onsuccess = function () {
          if (req.result) memory = req.result;
          resolve();
        };
        req.onerror = function () { resolve(); };
      } catch (e) { resolve(); }
    });
  });
}

export function epgFor(channelId: string): XmltvProgramme[] {
  return memory[channelId] || [];
}

export function epgNowNext(channelId: string, now: number): { now: XmltvProgramme | null; next: XmltvProgramme | null } {
  var list = epgFor(channelId);
  var cur: XmltvProgramme | null = null;
  var nxt: XmltvProgramme | null = null;
  for (var i = 0; i < list.length; i++) {
    var p = list[i];
    if (p.start <= now && p.stop > now) cur = p;
    else if (p.start > now && (!nxt || p.start < nxt.start)) nxt = p;
  }
  return { now: cur, next: nxt };
}

export function epgAllChannels(): string[] {
  var keys: string[] = [];
  for (var k in memory) if (Object.prototype.hasOwnProperty.call(memory, k)) keys.push(k);
  return keys;
}
