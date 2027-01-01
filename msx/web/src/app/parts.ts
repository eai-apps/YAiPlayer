/**
 * The video engines are separate files, asked for at the first channel. A newer release takes the old files
 * off the site, so a player left open in MSX over an update could not open a channel at all.
 * They are therefore taken in soon after the start; one that is gone all the same starts the pages anew.
 */
const MARK = "yai.fresh";

export function part<T>(p: Promise<T>): Promise<T> {
  return p.catch(function (e: any) { return renew().then(function (going) { if (going) return new Promise<T>(function () { /* the page is leaving */ }); throw e; }); });
}

/** Once in five minutes at most, and only while the pages themselves answer: a reload without a network loses the player. */
function renew(): Promise<boolean> {
  var last = 0;
  try { last = Number(sessionStorage.getItem(MARK)) || 0; } catch (e) { return Promise.resolve(false); }
  if (Date.now() - last < 300000) return Promise.resolve(false);
  return fetch(location.pathname, { cache: "no-store" }).then(function (r) {
    if (!r.ok) return false;
    sessionStorage.setItem(MARK, String(Date.now()));
    location.reload();
    return true;
  }).catch(function () { return false; });
}

export function warm(after: number): void {
  setTimeout(function () {
    import("mpegts.js").catch(function () { /* asked again at the channel */ });
    import("hls.js").catch(function () { /* asked again at the channel */ });
  }, after);
}
