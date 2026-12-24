import { describe, it, expect } from "vitest";
// @ts-expect-error plain JS modules of the server side
import { safeTarget, makeTicket, readTicket } from "../functions/_lib/common.js";
// @ts-expect-error plain JS module
import { rewriteManifest } from "../functions/api/get.js";
import { astraHls, plan, kindOf, World } from "../src/player/engines";
import { m3uCatchup } from "../src/data/catchup";
import { candidates, strip } from "../src/data/portal";
import { normalize } from "../src/data/catalog";
import { intent } from "../src/player/external";
import { index } from "../src/data/epg";

describe("relay", () => {
  it("refuses private and own addresses", () => {
    for (const u of ["http://127.0.0.1/", "http://10.1.1.1/", "http://192.168.0.1/", "http://169.254.169.254/", "http://localhost/", "http://[::1]/", "ftp://a.b/", "http://router/", "http://me.dev/x", "http://2130706433/"]) expect(safeTarget(u, "me.dev"), u).toBeNull();
    expect(safeTarget("http://1.2.3.4:8080/x", "me.dev")).not.toBeNull();
  });
  it("accepts only its own unexpired ticket", async () => {
    const env = { TICKET_KEY: "k".repeat(40) };
    const { ticket } = await makeTicket(env, "a");
    expect(await readTicket(env, ticket)).toBeTruthy();
    expect(await readTicket({ TICKET_KEY: "z".repeat(40) }, ticket)).toBeNull();
    expect(await readTicket(env, "9999999999" + ticket.slice(10))).toBeNull();
  });
  it("rewrites every address of a manifest", () => {
    const out = rewriteManifest('#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI="k.bin"\nseg/1.ts\nhttps://o.x/2.ts', "http://h.x/a/b.m3u8", (u: string) => "[" + u + "]");
    expect(out).toBe('#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI="[http://h.x/a/k.bin]"\n[http://h.x/a/seg/1.ts]\n[https://o.x/2.ts]');
  });
});
describe("playing", () => {
  const tv: World = { tv: true, avplay: false, mse: true, hls: true, https: true, token: true, gw: true }, pc: World = { ...tv, tv: false, hls: false };
  const says = (u: string, live: boolean, w: World, ok = true) => plan([u], live, "auto", w, ok).map((s) => s.how + "/" + s.kind);
  it("chooses a working way first", () => {
    expect(says("http://1.2.3.4:8000/play/a1", true, tv)).toEqual(["pass/ts", "hls/native", "ts/ts", "hls/hls"]); // Astra on Samsung: our server repacks only if the TV cannot
    expect(says("http://1.2.3.4:8000/play/a1", true, pc)[0]).toBe("pass/ts");
    expect(says("http://a.b/x.m3u8", true, tv)[0]).toBe("pass/native");
    expect(says("https://a.b/x.m3u8", true, tv)[0]).toBe("direct/native");
    expect(says("http://a.b/f.mkv", false, tv)).toEqual(["pass/native", "ts/ts", "hls/native"]);
    expect(says("http://a.b/f.mkv", false, tv, false)[0]).toBe("ts/ts"); // sound the TV cannot decode
    expect(says("http://a.b/f.mkv", false, { ...tv, gw: false })).toEqual(["cf/native"]);
    expect(says("http://a.b/f.mkv", false, { ...tv, token: false, gw: false })).toEqual([]);
    expect(says("http://a.b/1.ts", true, { ...tv, avplay: true })[0]).toBe("direct/avplay");
  });
  it("knows the HLS address of an Astra channel", () => {
    expect(astraHls("http://1.2.3.4:8000/play/a00a")).toBe("http://1.2.3.4:8000/play/a00a/index.m3u8");
    expect(astraHls("http://h/play/a1?token=x")).toBe("http://h/play/a1/index.m3u8?token=x");
    expect(astraHls("http://h/play/a1/index.m3u8")).toBe(""); expect(astraHls("http://h/live/u/p/1.ts")).toBe("");
  });
  it("knows formats", () => {
    expect(kindOf("http://a/x.m3u8?t=1")).toBe("hls"); expect(kindOf("http://a/live/u/p/1.ts")).toBe("ts");
    expect(kindOf("http://a/m.mpd")).toBe("dash"); expect(kindOf("http://a/f.mkv?x")).toBe("file"); expect(kindOf("http://a/u/p/12")).toBe("ts");
  });
  it("builds archive addresses", () => {
    const c: any = { url: "http://a/ch/index.m3u8", cu: "flussonic" };
    expect(m3uCatchup(c, 100, 160, 999)).toBe("http://a/ch/archive-100-60.m3u8");
    expect(m3uCatchup({ url: "http://a/1", cu: "shift" } as any, 100, 160, 999)).toBe("http://a/1?utc=100&lutc=999");
    expect(m3uCatchup({ url: "http://a/1", cu: "default", cuSrc: "http://b/${start}-{duration:60}" } as any, 120, 240, 999)).toBe("http://b/120-2");
  });
  it("hands a stream to Android players", () => expect(intent("http://a.b/c.ts?x=1", "T v", "is.xyz.mpv")).toBe("intent://a.b/c.ts?x=1#Intent;scheme=http;action=android.intent.action.VIEW;type=video/*;package=is.xyz.mpv;S.title=T%20v;end"));
});
describe("sources", () => {
  it("turns a get.php link into Xtream", () => expect(normalize({ id: "1", type: "m3u", name: "", url: "http://s.x:80/get.php?username=u&password=p%21&type=m3u_plus" })).toMatchObject({ type: "xtream", url: "http://s.x:80", username: "u", password: "p!" }));
  it("probes portals like Android", () => {
    expect(candidates("http://p/c/")).toEqual(["http://p/portal.php", "http://p/stalker_portal/server/load.php", "http://p/server/load.php"]);
    expect(strip("ffmpeg http://x/1")).toBe("http://x/1");
  });
  it("matches a guide by id and by name", async () => {
    const d = (x: number) => new Date(x).toISOString().replace(/[-:T]/g, "").slice(0, 14) + " +0000", n = Date.now();
    const xml = `<tv><channel id="a.ru"><display-name>Первый HD</display-name></channel><programme start="${d(n)}" stop="${d(n + 6e5)}" channel="a.ru"><title>Т</title></programme></tv>`;
    const r = await index(new TextEncoder().encode(xml), { channels: [{ id: "1", name: "Первый", num: "1", group: "", url: "" }], groups: [], epgUrl: "", at: 0 });
    expect(Object.keys(r)).toEqual(["~первый"]);
  });
});
