import { bare } from "../src/data/portal";
import { describe, it, expect } from "vitest";
// @ts-expect-error plain JS modules of the server side
import { safeTarget, makeTicket, readTicket } from "../functions/_lib/common.js";
// @ts-expect-error plain JS module
import { rewriteManifest } from "../functions/api/get.js";
import { astraHls, flussonicHls, plan, kindOf, World } from "../src/player/engines";
import { m3uCatchup } from "../src/data/catchup";
import { candidates, strip } from "../src/data/portal";
import { normalize } from "../src/data/catalog";
import { intent } from "../src/player/external";
import { Cutter, lines, norm } from "../src/data/guide-cut";
import { archDays, complete, pinEpisode, directPlay, splitCode, link, isSeasonRow, isEpisodeRow } from "../src/data/portal";
import { label, sameShow } from "../src/data/titles";
import { fromM3u } from "../src/data/catalog";
// @ts-expect-error plain JS module
import { onlyReports } from "../functions/api/v1/[[path]].js";
import { readSettings, readPicks } from "../src/account/account";
import { report } from "../src/account/reports";
import { stale } from "../src/data/refresh";
import { S, mySources, defaults } from "../src/app/state";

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
  it("knows the HLS address of a Flussonic channel", () => {
    expect(flussonicHls("http://h:8080/ch1/mpegts?token=a")).toBe("http://h:8080/ch1/index.m3u8?token=a");
    expect(flussonicHls("https://h/tv/ch1/mpegts")).toBe("https://h/tv/ch1/index.m3u8");
    expect(flussonicHls("http://h/ch1/index.m3u8")).toBe(""); expect(flussonicHls("http://h/mpegts")).toBe("");
  });
  it("knows formats", () => {
    expect(kindOf("http://a/x.m3u8?t=1")).toBe("hls"); expect(kindOf("http://a/live/u/p/1.ts")).toBe("ts");
    expect(kindOf("http://a/m.mpd")).toBe("dash"); expect(kindOf("http://a/f.mkv?x")).toBe("file"); expect(kindOf("http://a/u/p/12")).toBe("ts");
  });
  it("builds archive addresses", () => {
    const c: any = { url: "http://a/ch/index.m3u8", cu: "flussonic" };
    expect(m3uCatchup(c, 100, 160, 999)).toEqual(["http://a/ch/archive-100-60.m3u8", "http://a/ch/timeshift_abs-100.m3u8"]);
    expect(m3uCatchup({ url: "http://a/ch/mpegts?token=1", cu: "flussonic-ts" } as any, 100, 160, 999)[0]).toBe("http://a/ch/archive-100-60.ts?token=1");
    expect(m3uCatchup({ url: "http://a/ch/index.m3u8", cu: "flussonic" } as any, 100, 2000, 999)[0]).toBe("http://a/ch/timeshift_abs-100.m3u8"); // still on air
    expect(m3uCatchup({ url: "http://a/1?t=2", cu: "append", cuSrc: "?utc={utc}&lutc={lutc}" } as any, 100, 160, 999)).toEqual(["http://a/1?t=2&utc=100&lutc=999"]);
    expect(m3uCatchup({ url: "http://a/1", cu: "default", cuSrc: "http://b/{utc:Y-m-d}/${(b)yyyyMMdd-HHmm}/{H}" } as any, 86400, 90000, 999999)).toEqual(["http://b/1970-01-02/19700102-0000/00"]);
    expect(m3uCatchup({ url: "http://p:80/live/u/w/7.ts", cu: "xc" } as any, 100, 3700, 9999)[1]).toMatch(/^http:\/\/p:80\/streaming\/timeshift\.php\?username=u&password=w&stream=7&start=19(69|70)-.*&duration=60$/);
    expect(m3uCatchup({ url: "http://a/1", cu: "shift" } as any, 100, 160, 999)).toEqual(["http://a/1?utc=100&lutc=999"]);
    expect(m3uCatchup({ url: "http://a/1", cu: "default", cuSrc: "http://b/${start}-{duration:60}" } as any, 120, 240, 999)).toEqual(["http://b/120-2"]);
  });
  it("hands a stream to Android players", () => expect(intent("http://a.b/c.ts?x=1", "T v", "is.xyz.mpv")).toBe("intent://a.b/c.ts?x=1#Intent;scheme=http;action=android.intent.action.VIEW;type=video/*;package=is.xyz.mpv;S.title=T%20v;end"));
});
describe("portal films and archive", () => {
  it("counts archive days", () => { expect([archDays("72"), archDays(168), archDays("3"), archDays("0"), archDays(undefined)]).toEqual([3, 7, 3, 3, 3]); });
  it("completes a film link that is only a token", () => {
    expect(complete("?token=x", "http://h:80/f/A.mkv?old=1")).toBe("http://h:80/f/A.mkv?token=x");
    expect(complete("/v/1.mkv?t=1", "http://h/f/A.mkv")).toBe("http://h/v/1.mkv?t=1");
    expect(complete("http://z/1", "http://h/f")).toBe("http://z/1");
  });
  it("finds the right episode in a season kept as one address", () => { expect(pinEpisode("http://h/s02/S02E01.mkv?token=a", 5)).toBe("http://h/s02/S02E05.mkv?token=a"); });
  it("reads the archive of a whole playlist", () => {
    const c = fromM3u('#EXTM3U catchup="flussonic" catchup-days="7"\n#EXTINF:-1,А\nhttp://a/1/index.m3u8\n#EXTINF:-1 catchup-days="14",Б\nhttp://a/2/index.m3u8\n').channels;
    expect(c.map((x) => [x.arch, x.cu])).toEqual([[7, "flussonic"], [14, "flussonic"]]);
  });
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
    const now = Date.now(), c = new Cutter({ ids: { two: 1 }, names: { [norm("Первый HD")]: 1 }, from: now - 3 * 864e5, to: now + 7 * 864e5 });
    for (let i = 0; i < xml.length; i += 37) c.push(xml.slice(i, i + 37)); // pieces cut anywhere
    expect(Object.keys(c.map)).toEqual(["~первый"]);
    expect(lines(c.out[c.map["~первый"]]).length).toBeGreaterThan(0);
  });
});

describe("account", () => {
  it("lets a TV write only its report about a playlist", () => {
    const ok = { id: "st_a", profileId: "p", kind: "source_status", data: { source: "a" } };
    const say = (c: object) => onlyReports(JSON.stringify({ changes: [c] }));
    expect(say(ok)).toBe(true);
    for (const bad of [{ ...ok, kind: "source" }, { ...ok, id: "a" }, { ...ok, deleted: true }, { ...ok, secret: "x" }]) expect(say(bad)).toBe(false);
    expect(onlyReports("{")).toBe(false);
    expect(onlyReports('{"changes":[]}')).toBe(false);
  });
  it("shows a sub-profile its own source only, and nothing when left empty", () => {
    const was = { ...S };
    Object.assign(S, defaults(), {
      profiles: [{ id: "m", name: "sly", isMain: true, shareSources: false }, { id: "k", name: "kino", isMain: false, shareSources: true }],
      sources: [{ id: "a", type: "m3u", name: "a", url: "", cloud: true, profileId: "m" }, { id: "tv", type: "m3u", name: "tv", url: "" }],
      picks: readPicks([{ kind: "profile_sources", profileId: "k", data: { sources: [] } }]), profileId: "k"
    });
    expect(mySources()).toEqual([]);
    S.picks = { k: ["a"] }; expect(mySources().map((s) => s.id)).toEqual(["a"]);
    S.profileId = "m"; expect(mySources().map((s) => s.id)).toEqual(["a", "tv"]);
    Object.assign(S, was);
  });
  it("takes the refresh settings it knows", () => {
    expect(readSettings([{ kind: "source_settings", data: { source: "a", playlistRefresh: "HOURS_6", epgRefresh: "SOMETIMES" } }])).toEqual({ a: { playlist: "HOURS_6" } });
    const h = 3600000, now = Date.now();
    expect(stale(undefined, now - 25 * h, 24 * h, now)).toBe(true);
    expect(stale("OFF", 0, h, now)).toBe(false);
    expect(stale("HOURS_6", now - 7 * h, 24 * h, now)).toBe(true);
    expect(stale("MANUAL:3", now - 48 * h, h, now)).toBe(false);
    expect(stale("STARTUP", now - 100 * h, h, now)).toBe(true);
  });
  it("reports only what is newer and keeps what it does not know", () => {
    const cat = { at: 2000, channels: [{ name: "Раз", epg: "one" }, { name: "Два" }] };
    const old = { source: "a", playlistAt: 1000, epgAt: 5000, movies: 7, newMovies: ["Кино"], newAt: 900, withEpg: 3 };
    const r = report("a", "LG TV", 9000, cat, { at: 1500, map: { one: "1" } }, old, ["Раз"])!;
    expect(r.data).toMatchObject({ playlistAt: 2000, channels: 2, epgAt: 5000, withEpg: 3, movies: 7, newChannels: ["Два"], newMovies: [], newAt: 9000 });
    expect(report("a", "LG TV", 9000, cat, null, { playlistAt: 2000 }, null)).toBeNull();
    const first = report("a", "LG TV", 9000, cat, { at: 1500, map: { one: "1" } }, null, null)!;
    expect(first.data).toMatchObject({ withEpg: 1, noEpg: 1 });
    expect(first.data.newChannels).toBeUndefined();
  });
});

describe("operator portal", () => {
  it("plays a channel's own address, whatever its path (п.469)", async () => {
    for (const u of ["http://192.0.2.1:80/discoverychannel/mpegts", "http://portal.example:80/user/key/3696", "http://host/live/1.ts", "http://host/play/live.php?stream=1"]) expect(directPlay(u), u).toBe(true);
    for (const u of ["http://portal.example/ch/12345_", "http://portal.example/stalker_portal/ch/12345", "http://localhost/ch/7_", "http://127.0.0.1:80/a/mpegts", "http://portal.example/", "rtmp://h/a"]) expect(directPlay(u), u).toBe(false);
    const s = { id: "p", type: "stalker" as const, name: "", url: "http://portal.example/c/" };
    expect(await link(s, "ffmpeg http://192.0.2.1:80/discoverychannel/mpegts", "itv")).toBe("http://192.0.2.1:80/discoverychannel/mpegts");
  });
  it("reads season and episode from a code (п.444)", () => {
    expect(splitCode(1002009)).toEqual({ season: 2, num: 9 });
    expect(splitCode(12)).toBeNull(); expect(splitCode(1000000)).toBeNull(); expect(splitCode(2000001)).toBeNull();
  });
  it("takes no film for a season or an episode (п.447)", () => {
    expect(isSeasonRow({ id: "5", season_number: "" }, "77")).toBe(false);
    expect(isSeasonRow({ id: "5", video_id: "77" }, "77")).toBe(true);
    expect(isEpisodeRow({ id: "5" }, "3")).toBe(false);
    expect(isEpisodeRow({ id: "5", series_number: "2" }, "3")).toBe(true);
  });
  it("shows a title without service tags (п.461)", () => {
    expect(label("Гарри Поттер [02 из 08] [ua] [ru]")).toBe("Гарри Поттер");
    expect(label("Кино [4K] [EN] [ru]")).toBe("Кино [4K] [EN]");
    expect(label("Король гольфа [S02] [05 из 06]")).toBe("Король гольфа");
    expect(sameShow("Х [01 из 10]", "Х [02 из 10] [ua]")).toBe(true);
  });
});

describe("portal 31.12", () => {
  const tv: World = { tv: true, avplay: false, mse: true, hls: true, https: true, token: true, gw: true };
  const order = (first: boolean) => plan(["http://x/live/index.m3u8"], true, "auto", tv, true, false, first).map((s) => s.how + "/" + s.kind).slice(0, 2);
  it("opens portal channels with our own HLS player on a TV, others as before", () => {
    expect(order(true)).toEqual(["pass/hls", "pass/native"]);
    expect(order(false)).toEqual(["pass/native", "pass/hls"]);
  });
  it("shows channel names without the portal's HTML", () => {
    expect(bare("Amedia 1 <span style=color:lime>HD</span>")).toBe("Amedia 1 HD");
    expect(bare("Amedia 2 <span style=color:lime>HD</sp")).toBe("Amedia 2 HD");
    expect(bare("Кино & <3")).toBe("Кино & <3");
  });
});

describe("http page on a TV (п.511)", () => {
  it("takes Astra and portal streams from the provider itself before asking our server", () => {
    const tv: World = { tv: true, avplay: false, mse: true, hls: true, https: false, token: true, gw: true };
    const steps = plan(["http://a.b/play/a1"], true, "auto", tv, true).map((s) => s.how + "/" + s.kind);
    expect(steps.slice(0, 3)).toEqual(["direct/native", "direct/ts", "pass/ts"]);
    expect(plan(["http://a.b/play/a1"], true, "auto", { ...tv, https: true }, true).some((s) => s.how === "direct")).toBe(false);
  });
});
