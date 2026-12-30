// @ts-check
// The classic theme's storage of sources (IndexedDB, one record a playlist).

const NAME = 'yaiplayer';
const STORE = 'playlists';

/** The database, or null when the classic theme has not made it yet: this never creates it. */
export function classicDb() {
  return new Promise((resolve) => {
    const request = indexedDB.open(NAME);
    request.onupgradeneeded = () => request.transaction?.abort();
    request.onsuccess = () => {
      const db = request.result;
      db.onversionchange = () => db.close();
      if (db.objectStoreNames.contains(STORE)) resolve(db);
      else { db.close(); resolve(null); }
    };
    request.onerror = () => resolve(null);
  });
}

/** Each record in turn, or the one asked for. The visitor must be done with it before it returns. */
export function openClassic(db, visit, id) {
  return new Promise((resolve, reject) => {
    const tx = db.transaction(STORE, 'readonly');
    const store = tx.objectStore(STORE);
    const request = id === undefined ? store.openCursor() : store.get(id);
    request.onsuccess = () => {
      if (id !== undefined) { if (request.result) visit(request.result); return; }
      const cursor = request.result;
      if (!cursor) return;
      visit(cursor.value);
      cursor.continue();
    };
    tx.oncomplete = () => resolve(undefined);
    tx.onerror = tx.onabort = () => reject(tx.error);
  });
}

/** One record changed where it stands. */
export function changeClassic(db, id, change) {
  return new Promise((resolve, reject) => {
    const tx = db.transaction(STORE, 'readwrite');
    const store = tx.objectStore(STORE);
    const request = store.get(id);
    request.onsuccess = () => {
      const row = request.result;
      if (row && change(row) !== false) store.put(row);
    };
    tx.oncomplete = () => resolve(undefined);
    tx.onerror = tx.onabort = () => reject(tx.error);
  });
}
