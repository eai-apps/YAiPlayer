import { config } from "./config";

var now = 0;

/** fetch() to the account door that answers. Only a dead line moves on to the next one: an answer, even a refusal, is an answer. */
export function door(path: string, init?: RequestInit, ms?: number): Promise<Response> {
  var all = config.doors, tried = 0;
  function one(): Promise<Response> {
    var at = now % all.length, last = ++tried >= all.length;
    return timed(all[at] + path, init, last ? 0 : ms || 15000).then(function (r) {
      // 502-504: our server is up but cannot reach the account itself
      if (!last && r.status >= 502 && r.status <= 504) { now = at + 1; return one(); }
      return r;
    }, function (e) {
      if (last) throw e;
      now = at + 1;
      return one();
    });
  }
  return one();
}

function timed(url: string, init: RequestInit | undefined, ms: number): Promise<Response> {
  if (!ms) return fetch(url, init);
  return new Promise(function (ok, bad) {
    var t = setTimeout(function () { bad(new Error("timeout")); }, ms);
    fetch(url, init).then(function (r) { clearTimeout(t); ok(r); }, function (e) { clearTimeout(t); bad(e); });
  });
}
