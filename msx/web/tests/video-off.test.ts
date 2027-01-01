// Video does not go through our servers: the site's relay passes lists and pictures only.
import { describe, expect, it, vi, afterEach } from "vitest";
// @ts-ignore plain JS
import { makeTicket, b64uText } from "../functions/_lib/common.js";
// @ts-ignore plain JS
import { onRequestGet } from "../functions/api/get.js";
import { plan, world } from "../src/player/engines";

const env = { TICKET_KEY: "k".repeat(40) };
const ts = () => { const b = new Uint8Array(188 * 4); for (let i = 0; i < 4; i++) { b[i * 188] = 0x47; b[i * 188 + 2] = 17; } return b; };

async function ask(body: string | Uint8Array, more = "", extra: object = {}) {
  const f = vi.fn(async () => new Response(body as any));
  vi.stubGlobal("fetch", f);
  const { ticket } = await makeTicket(env, "a");
  const url = "https://site.test/api/get?t=" + ticket + "&u=" + b64uText("http://provider.example/x") + more;
  const res = await onRequestGet({ request: new Request(url, { headers: { Range: "bytes=1000-" } }), env: { ...env, ...extra } } as any);
  return { res, sent: (f.mock.calls[0] as any)?.[1]?.headers };
}

describe("the site's relay without video", () => {
  afterEach(() => vi.unstubAllGlobals());
  it("passes a playlist and asks for it from the start", async () => {
    const { res, sent } = await ask("#EXTM3U\n#EXTINF:-1,Канал\nhttp://a.example/1\n");
    expect(res.status).toBe(200);
    expect(await res.text()).toContain("#EXTINF");
    expect(sent.Range).toBeUndefined();
  });
  it("passes a picture", async () => {
    const { res } = await ask(new Uint8Array([0x89, 0x50, 0x4e, 0x47, 13, 10, 26, 10, 0, 0, 0, 13]));
    expect(res.headers.get("Content-Type")).toBe("image/png");
  });
  it("opens a packed guide", async () => {
    const packed = await new Response(new Blob(["<?xml version=\"1.0\"?><tv></tv>"]).stream().pipeThrough(new (globalThis as any).CompressionStream("gzip"))).arrayBuffer();
    const { res } = await ask(new Uint8Array(packed));
    expect(await res.text()).toContain("<tv>");
  });
  it("refuses video, and the stream mode altogether", async () => {
    expect((await ask(ts())).res.status).toBe(415);
    expect((await ask("#EXTM3U\n", "&m=stream")).res.status).toBe(403);
  });
  it("cuts off text that turns into something else", async () => {
    const mix = new ReadableStream({ start(c) { c.enqueue(new TextEncoder().encode("#EXTM3U\n".repeat(100))); c.enqueue(ts()); c.close(); } });
    const { res } = await ask(mix as any);
    await expect(res.text()).rejects.toThrow();
  });
});

describe("ways of playing without video through us", () => {
  it("only direct ones are left, signed in or not", () => {
    vi.stubGlobal("document", { createElement: () => ({ canPlayType: () => "probably" }) });
    vi.stubGlobal("window", { MediaSource: function () { /* */ }, webapis: { avplay: {} } });
    vi.stubGlobal("navigator", { userAgent: "Mozilla/5.0 (SMART-TV; Linux; Tizen 5.0)" });
    vi.stubGlobal("location", { protocol: "http:" });
    for (const url of ["http://a.example/live.ts", "http://a.example/index.m3u8", "http://a.example/film.mkv"]) {
      const w = { ...world(true, true), video: false };
      const steps = plan([url], true, "auto", w, true);
      expect(steps.every((s) => s.how === "direct")).toBe(true);
    }
    vi.unstubAllGlobals();
  });
});
