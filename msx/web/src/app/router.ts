export function parseHash(): { name: string; query: { [k: string]: string } } {
  var h = (location.hash || "#/home").replace(/^#/, "");
  if (h.charAt(0) !== "/") h = "/" + h;
  var q: { [k: string]: string } = {};
  var qi = h.indexOf("?");
  var path = qi >= 0 ? h.slice(0, qi) : h;
  if (qi >= 0) {
    var parts = h.slice(qi + 1).split("&");
    for (var i = 0; i < parts.length; i++) {
      var kv = parts[i].split("=");
      q[decodeURIComponent(kv[0])] = decodeURIComponent(kv[1] || "");
    }
  }
  var name = path.replace(/^\//, "") || "home";
  return { name: name, query: q };
}

export function go(name: string, query?: { [k: string]: string }): void {
  var h = "#/" + name;
  if (query) {
    var bits: string[] = [];
    for (var k in query) if (Object.prototype.hasOwnProperty.call(query, k)) bits.push(encodeURIComponent(k) + "=" + encodeURIComponent(query[k]));
    if (bits.length) h += "?" + bits.join("&");
  }
  if (location.hash !== h) location.hash = h;
}
