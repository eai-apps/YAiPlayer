var mem: { [k: string]: string } = {};

export function cacheSet(key: string, value: string): void {
  mem[key] = value;
  try { localStorage.setItem("yai.cache." + key, value); } catch (e) { /* quota */ }
}

export function cacheGet(key: string): string | null {
  if (mem[key]) return mem[key];
  try {
    var v = localStorage.getItem("yai.cache." + key);
    if (v) mem[key] = v;
    return v;
  } catch (e) {
    return null;
  }
}

export function cacheClear(): void {
  mem = {};
  try {
    var keys: string[] = [];
    for (var i = 0; i < localStorage.length; i++) {
      var k = localStorage.key(i);
      if (k && k.indexOf("yai.cache.") === 0) keys.push(k);
    }
    for (var j = 0; j < keys.length; j++) localStorage.removeItem(keys[j]);
  } catch (e) { /* ignore */ }
}
