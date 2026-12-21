export interface SubCue {
  start: number;
  end: number;
  text: string;
}

function parseTs(s: string): number {
  var m = s.replace(",", ".").match(/(?:(\d+):)?(\d+):(\d+)(?:\.(\d+))?/);
  if (!m) return 0;
  var h = m[1] ? parseInt(m[1], 10) : 0;
  var min = parseInt(m[2], 10);
  var sec = parseInt(m[3], 10);
  var ms = m[4] ? parseInt((m[4] + "000").slice(0, 3), 10) : 0;
  return h * 3600 + min * 60 + sec + ms / 1000;
}

export function parseVttOrSrt(raw: string): SubCue[] {
  var text = String(raw || "").replace(/\r/g, "");
  var blocks = text.split(/\n\n+/);
  var out: SubCue[] = [];
  for (var i = 0; i < blocks.length; i++) {
    var lines = blocks[i].split("\n");
    var timeLine = "";
    var body: string[] = [];
    for (var j = 0; j < lines.length; j++) {
      if (lines[j].indexOf("-->") >= 0) timeLine = lines[j];
      else if (timeLine && lines[j]) body.push(lines[j]);
    }
    if (!timeLine) continue;
    var parts = timeLine.split("-->");
    out.push({ start: parseTs(parts[0]), end: parseTs(parts[1]), text: body.join("\n") });
  }
  return out;
}

export function cueAt(cues: SubCue[], t: number): string {
  for (var i = 0; i < cues.length; i++) if (t >= cues[i].start && t <= cues[i].end) return cues[i].text;
  return "";
}
