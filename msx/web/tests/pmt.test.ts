import { describe, it, expect } from "vitest";
import { parsePmt } from "../src/player/pmt";
import { langName } from "../src/player/lang";

const chars = (s: string) => Array.from(s).map((c) => c.charCodeAt(0));
/** Packets of one table; long ones go over several. */
function packets(pid: number, sec: number[]): number[] {
  const out: number[] = [];
  let data = [0, ...sec], first = true;
  while (data.length) {
    const p = [0x47, (first ? 0x40 : 0) | (pid >> 8), pid & 0xff, 0x10, ...data.slice(0, 184)];
    while (p.length < 188) p.push(0xff);
    out.push(...p);
    data = data.slice(184);
    first = false;
  }
  return out;
}
const table = (id: number, body: number[]) => [id, 0xb0 | ((body.length + 9) >> 8), (body.length + 9) & 0xff, 0, 1, 0xc1, 0, 0, ...body, 0, 0, 0, 0];
const es = (type: number, pid: number, desc: number[]) => [type, 0xe0 | (pid >> 8), pid & 0xff, 0xf0, desc.length, ...desc];
const lang = (l: string) => [0x0a, 4, ...chars(l), 0];

describe("the table of a channel", function () {
  const langs = ["eng", "cze", "tur", "bul", "rus", "hun", "pol", "dut"];
  const body = [0xe0, 0x65, 0xf0, 0, ...es(0x1b, 101, [])];
  langs.forEach((l, i) => body.push(...es(3, 200 + i, lang(l))));
  ["dut", "rum", "dan", "nor", "swe", "fin", "gre", "ara", "srp"].forEach((l, i) => body.push(...es(6, 300 + i, [0x59, 8, ...chars(l), 0x10, 0, 1, 0, 1])));
  body.push(...es(6, 400, [0x6a, 1, 0, ...lang("ukr")]));
  const ts = new Uint8Array([...packets(0, table(0, [0, 1, 0xf0, 0])), ...packets(0x1000, table(2, body)), ...packets(101, [1, 2, 3])]);

  it("lists sound and subtitle languages in their order", function () {
    const r = parsePmt(ts)!;
    expect(r.audio.map((a) => a.lang)).toEqual([...langs, "ukr"]);
    expect(r.audio.map((a) => a.js)).toEqual([true, true, true, true, true, true, true, true, false]);
    expect(r.subs.length).toBe(9);
    expect(r.audio.map((a) => langName(a.lang))).toContain("Čeština");
    expect(r.subs.map(langName).every((n) => n.length > 3)).toBe(true);
  });
  it("is found after some bytes of a cut packet", function () {
    expect(parsePmt(new Uint8Array([1, 2, 3, ...ts]))!.audio.length).toBe(9);
  });
  it("is nothing in a playlist", function () {
    expect(parsePmt(new Uint8Array(chars("#EXTM3U\n".repeat(200))))).toBeNull();
  });
});
