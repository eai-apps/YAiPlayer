export interface XmltvProgramme {
  channel: string;
  start: number;
  stop: number;
  title: string;
  desc: string;
}

function parseXmltvTime(s: string): number {
  var m = String(s || "").match(/^(\d{4})(\d{2})(\d{2})(\d{2})(\d{2})(\d{2})?\s*([+-]\d{4})?/);
  if (!m) return 0;
  var iso = m[1] + "-" + m[2] + "-" + m[3] + "T" + m[4] + ":" + m[5] + ":" + (m[6] || "00");
  var tz = m[7] ? (m[7].slice(0, 3) + ":" + m[7].slice(3)) : "Z";
  var t = Date.parse(iso + tz);
  return isNaN(t) ? 0 : t;
}

function textOf(block: string, tag: string): string {
  var re = new RegExp("<" + tag + "[^>]*>([\\s\\S]*?)</" + tag + ">", "i");
  var m = block.match(re);
  if (!m) return "";
  return m[1].replace(/<!\[CDATA\[|\]\]>/g, "").replace(/<[^>]+>/g, "").replace(/^\s+|\s+$/g, "");
}

function programmeFrom(attrs: string, body: string): XmltvProgramme {
  var ch = (attrs.match(/channel="([^"]*)"/i) || [])[1] || "";
  var start = parseXmltvTime((attrs.match(/start="([^"]*)"/i) || [])[1] || "");
  var stop = parseXmltvTime((attrs.match(/stop="([^"]*)"/i) || [])[1] || "");
  return {
    channel: ch,
    start: start,
    stop: stop,
    title: textOf(body, "title") || "—",
    desc: textOf(body, "desc")
  };
}

export function parseXmltv(raw: string): XmltvProgramme[] {
  return parseXmltvStream(String(raw || ""));
}

/** Потоковый разбор: идём по тексту кусками, не строя DOM всего файла. */
export function parseXmltvStream(raw: string): XmltvProgramme[] {
  var text = String(raw || "");
  var out: XmltvProgramme[] = [];
  var pos = 0;
  var lower = text.toLowerCase();
  while (pos < text.length) {
    var open = lower.indexOf("<programme", pos);
    if (open < 0) break;
    var tagEnd = text.indexOf(">", open);
    if (tagEnd < 0) break;
    var close = lower.indexOf("</programme>", tagEnd);
    if (close < 0) break;
    var attrs = text.slice(open + 10, tagEnd);
    var body = text.slice(tagEnd + 1, close);
    try {
      out.push(programmeFrom(attrs, body));
    } catch (e) { /* битый блок пропускаем */ }
    pos = close + 12;
  }
  return out;
}

export function clipWindow(list: XmltvProgramme[], now: number, tzShiftMin: number): XmltvProgramme[] {
  var shift = tzShiftMin * 60000;
  var from = now - 24 * 3600000;
  var to = now + 7 * 24 * 3600000;
  var out: XmltvProgramme[] = [];
  for (var i = 0; i < list.length; i++) {
    var p = list[i];
    var start = p.start + shift;
    var stop = p.stop + shift;
    if (stop < from || start > to) continue;
    out.push({ channel: p.channel, start: start, stop: stop, title: p.title, desc: p.desc });
  }
  return out;
}
