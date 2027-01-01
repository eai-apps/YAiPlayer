import { test, expect, Page } from "@playwright/test";
const T = "/tv/";
let errors: string[] = [];
test.beforeEach(async ({ page }) => { errors = []; page.on("pageerror", (e) => errors.push(e.message)); });
test.afterEach(() => expect(errors).toEqual([]));

const on = (p: Page) => p.evaluate(() => { const l = document.querySelectorAll(".f.on"); return Array.from(l).map((x) => x.getAttribute("data-fid")).join(","); });
const id = (p: Page, i: string) => p.locator('[data-fid="' + i + '"]').last();
async function press(p: Page, ...k: string[]) { for (const x of k) { await p.keyboard.press(x); await p.waitForTimeout(40); } }
async function guest(p: Page) { await p.goto(T); await id(p, "in-skip").click(); await expect(id(p, "ns-add")).toBeVisible(); }
async function login(p: Page) {
  await p.goto(T);
  await id(p, "in-user").click(); await p.keyboard.type("demo");
  await id(p, "in-pass").click(); await p.keyboard.type("demo-pass"); await p.keyboard.press("Enter");
  await expect(p.locator(".person")).toHaveCount(3);
}
async function playing(p: Page) { await expect.poll(() => p.evaluate(() => { const v = document.querySelector("video"); return v ? v.currentTime : 0; }), { timeout: 30000 }).toBeGreaterThan(0.5); }

async function leave(p: Page) { for (let i = 0; i < 3 && await p.locator(".player").count(); i++) await press(p, "Escape"); await expect(p.locator(".player")).toHaveCount(0); }

test("guest adds a playlist with the mouse and it plays", async ({ page }) => {
  await guest(page);
  await id(page, "ns-add").click();
  await id(page, "a-save").click();
  await expect(page.locator(".err")).toHaveText("Введите адрес.");
  await id(page, "a-url").click(); await page.keyboard.type("http://127.0.0.1:4180/page");
  await id(page, "a-save").click();
  await expect(page.locator(".err")).toContainText("не плейлист");
  await page.locator('[data-fid="a-url"] input').fill("http://127.0.0.1:4180/list.m3u");
  await id(page, "a-save").click();
  await expect(id(page, "c-0")).toContainText("Канал 1");
  await expect(id(page, "c-0")).toContainText("Передача сейчас");
  await id(page, "c-0").click(); await playing(page);
  await leave(page);
  await expect(page.locator(".player")).toHaveCount(0);
  expect(await on(page)).toBe("c-0");
  await id(page, "c-1").click(); await playing(page); // raw MPEG-TS
});

test("the remote alone: on-screen keyboard types a full address", async ({ page }) => {
  await page.goto(T + "?keys=1");
  await press(page, "ArrowDown", "ArrowDown", "ArrowDown", "Enter");
  await expect(id(page, "ns-add")).toBeVisible();
  await press(page, "ArrowRight", "Enter");
  await expect(id(page, "a-url")).toBeVisible();
  await press(page, "ArrowDown");
  expect(await on(page)).toBe("a-url");
  await press(page, "Enter");
  await expect(page.locator(".kb")).toBeVisible();
  for (const k of ["k-http", "k-l", "k-:", "k-/", "k-bs"]) await id(page, k).click();
  await expect(page.locator(".kb-v")).toHaveText("http://l:");
  await press(page, "ArrowUp"); expect(await on(page)).not.toBe("");
  await id(page, "k-ok").click();
  await expect(page.locator('[data-fid="a-url"] input')).toHaveValue("http://l:");
});

test("sign in: playlists, favourites, portal and streams come through the relay", async ({ page }) => {
  await page.goto(T);
  await id(page, "in-user").click(); await page.keyboard.type("demo");
  await id(page, "in-pass").click(); await page.keyboard.type("nope"); await id(page, "in-go").click();
  await expect(page.locator(".err")).toContainText("Неверный логин");
  await login(page);
  await id(page, "pf-0").click();
  await expect(page.locator(".hero")).toContainText("Икс 1");
  await expect(page.locator(".shelf", { hasText: "Избранные каналы" })).toContainText("Икс 1");
  await id(page, "h-play").click(); await playing(page);
  await leave(page);
  await id(page, "nav-movies").click(); await id(page, "v-0").click(); await expect(page.locator(".ti")).toContainText("Кино 1");
  await id(page, "t-play").click(); await playing(page); await leave(page);
  await id(page, "nav-series").click(); await id(page, "v-0").click(); await expect(id(page, "e-41")).toContainText("Пилот");
  await id(page, "src").click(); await id(page, "opt-1").click();
  await id(page, "nav-tv").click(); await expect(id(page, "c-0")).toContainText("Портал 7");
  await id(page, "c-0").click(); await playing(page); await leave(page);
  await id(page, "nav-movies").click(); await expect(id(page, "v-0")).toContainText("Фильм с портала"); // its link opens only once
  await id(page, "v-0").click(); await id(page, "t-play").click(); await playing(page); await leave(page);
  // shows found among the films: names without service tags, seasons out of the episode codes
  await id(page, "nav-series").click(); await expect(id(page, "v-0")).toContainText("Король гольфа2026");
  await id(page, "v-0").click(); await expect(id(page, "sn-2")).toBeVisible(); await expect(page.locator(".ti .h1")).toHaveText("Король гольфа");
  await id(page, "sn-2").click(); await id(page, "e-77:1002001").click(); await playing(page);
});

test("a sub-profile left empty stays empty, and the TV reports what it loaded", async ({ page, request }) => {
  await login(page);
  await id(page, "pf-2").click();
  await expect(page.locator(".page")).toContainText("Подпрофиль пустой");
  await expect(page.locator(".pill")).toHaveCount(0);
  await page.reload();
  await expect(page.locator(".page")).toContainText("Подпрофиль пустой");
  await id(page, "nav-settings").click(); await id(page, "s-src").click();
  await expect(id(page, "sr-add")).toBeVisible();
  await page.evaluate(() => { const s = JSON.parse(localStorage.getItem("yai.msx2")!); s.profileId = "main"; localStorage.setItem("yai.msx2", JSON.stringify(s)); });
  await page.goto(T);
  await expect(page.locator(".hero")).toContainText("Икс 1");
  const sent = async () => (await (await request.get("/__sent")).json()) as any[];
  await expect.poll(async () => (await sent()).some((c) => c.id === "st_src-x" && c.data.channels === 1), { timeout: 40000 }).toBe(true);
  expect((await sent()).every((c) => c.kind === "source_status" && c.profileId === "main")).toBe(true);
});

test("sign in with a phone code", async ({ page, request }) => {
  await page.goto(T);
  await expect(page.locator(".code")).toHaveText("ABC-DEF");
  await request.get("/__confirm");
  await expect(page.locator(".person")).toHaveCount(3, { timeout: 15000 });
  await id(page, "pf-1").click();
  await expect(page.locator(".pill")).toBeVisible();
  await id(page, "src").click();
  await expect(page.locator(".opt")).toHaveCount(3); // shared from the main profile plus its own
  await expect(page.locator(".menu")).not.toContainText("нужен вход"); // the data key arrived, secrets open
});

test("every menu item and every settings card opens and closes", async ({ page }) => {
  await page.goto(T + "?mock=1");
  for (const n of ["tv", "guide", "movies", "series", "favs", "search", "settings", "home"]) {
    await id(page, "nav-" + n).click();
    await expect(page.locator(".tab.sel")).toHaveAttribute("data-fid", "nav-" + n);
    expect((await on(page)).split(",").length).toBe(1);
  }
  await id(page, "nav-settings").click();
  const cards = await page.locator(".set").evaluateAll((l) => l.map((x) => x.getAttribute("data-fid")!));
  expect(cards.length).toBeGreaterThan(14);
  for (const c of cards) {
    if (c === "s-ref") continue;
    await id(page, c).click();
    await page.waitForTimeout(80);
    if (c === "s-about") continue;
    expect(await page.locator(".dlg, .page .form, .solo, .narrow").count(), c).toBeGreaterThan(0);
    await page.keyboard.press("Escape");
    await expect(id(page, "s-src")).toBeVisible();
  }
});

test("arrows reach everything on the TV screen and in the player", async ({ page }) => {
  await page.goto(T + "?mock=1#/tv");
  await expect(id(page, "c-0")).toBeVisible();
  expect(await on(page)).toBe("c-0");
  for (let i = 0; i < 60; i++) await page.keyboard.press("ArrowDown");
  expect(await on(page)).toBe("c-60");
  await expect(id(page, "c-60")).toBeInViewport();
  await press(page, "ArrowLeft"); expect(await on(page)).toBe("g-0");
  await press(page, "ArrowDown", "ArrowDown", "ArrowDown"); await page.waitForTimeout(500);
  await press(page, "ArrowRight"); expect(await on(page)).toBe("c-0");
  await expect(id(page, "c-0")).toContainText("Канал 1");
  await press(page, "ArrowRight"); expect(await on(page)).toContain("in-");
  await press(page, "ArrowLeft"); await press(page, "ArrowLeft"); await press(page, "ArrowLeft"); await press(page, "ArrowLeft"); await press(page, "ArrowLeft");
  expect(await on(page)).toBe("nav-tv");
});

test("player buttons all answer", async ({ page }) => {
  await guest(page);
  await id(page, "ns-add").click();
  await page.locator('[data-fid="a-url"] input').fill("http://127.0.0.1:4180/list.m3u"); await id(page, "a-save").click();
  await id(page, "c-0").click(); await playing(page);
  for (const b of ["p-list", "p-size", "p-eng", "p-ext"]) { await id(page, b).click(); await expect(page.locator(".dlg")).toBeVisible(); await page.keyboard.press("Escape"); await expect(page.locator(".dlg")).toHaveCount(0); }
  await id(page, "p-fav").click(); await expect(id(page, "p-fav")).toHaveClass(/sel/);
  await id(page, "p-audio").click(); await expect(page.locator(".toast")).toBeVisible();
  await id(page, "p-play").click(); expect(await page.evaluate(() => document.querySelector("video")!.paused)).toBe(true);
  await id(page, "p-play").click(); expect(await page.evaluate(() => document.querySelector("video")!.paused)).toBe(false);
  await id(page, "p-next").click(); await expect(page.locator(".p-title")).toHaveText("Канал 2"); await playing(page);
  await page.keyboard.press("PageUp"); await expect(page.locator(".p-title")).toHaveText("Канал 3");
  await press(page, "2", "5"); await expect(page.locator(".p-title")).toHaveText("Канал 25", { timeout: 4000 });
  await id(page, "p-eng").click();
  const dl = page.waitForEvent("download");
  await page.keyboard.press("Escape"); await id(page, "p-ext").click(); await id(page, "opt-0").click();
  expect((await dl).suggestedFilename()).toContain(".m3u");
});

test.describe("Samsung TV", () => {
  test.use({ userAgent: "Mozilla/5.0 (SMART-TV; LINUX; Tizen 6.5) AppleWebKit/537.36 (KHTML, like Gecko) 85.0.4183.93/6.5 TV Safari/537.36", viewport: { width: 1920, height: 1080 } });
  const type = async (p: Page, i: string, t: string) => { await id(p, i).click(); await expect(p.locator(".kb")).toBeVisible(); await p.keyboard.type(t); await id(p, "k-ok").click(); };
  const sound = (p: Page) => p.evaluate(() => { const v = document.querySelector("video") as any; return v ? v.webkitAudioDecodedByteCount : 0; });
  async function enterTv(p: Page) {
    await p.goto(T);
    await type(p, "in-user", "demo"); await type(p, "in-pass", "demo-pass"); await id(p, "in-go").click();
    await id(p, "pf-0").click(); await expect(p.locator(".hero")).toBeVisible();
  }
  test("Astra streams play with sound and survive a cut line", async ({ page }) => {
    await enterTv(page);
    await page.goto(T + "#/add"); await page.reload();
    await type(page, "a-url", "http://iptv.test/astra.m3u"); await id(page, "a-save").click();
    await id(page, "c-0").click(); await playing(page);
    await expect.poll(() => sound(page)).toBeGreaterThan(1000);
    await leave(page);
    await id(page, "c-1").click(); await playing(page);
    // the line is cut every 10 s; the screen connects again, so its clock may restart: count the seconds that really played
    let played = 0, before = 0, gap = 0, worst = 0;
    for (let i = 0; i < 64; i++) {
      await page.waitForTimeout(500);
      const t = await page.evaluate(() => { const v = document.querySelector("video"); return v ? v.currentTime : 0; });
      const d = t - before; before = t;
      if (d > 0.1 && d < 3) { played += d; gap = 0; } else worst = Math.max(worst, ++gap);
    }
    console.log("played", played.toFixed(1), "of 32 s, longest stop", worst / 2, "s");
    expect(played).toBeGreaterThan(18); expect(worst).toBeLessThan(14);
    await expect(page.locator(".err.dlg")).toHaveCount(0);
  });
  test("widget: Samsung's player stands still, the next player is given time to open", async ({ page }) => {
    test.setTimeout(120000);
    await page.addInitScript(() => {
      const no = () => { /* nothing */ };
      (window as any).webapis = { avplay: { open: no, close: no, stop: no, play: no, pause: no, seekTo: no, setDisplayRect: no, setDisplayMethod: no, setListener: no, prepareAsync: (ok: () => void) => setTimeout(ok, 50), getCurrentTime: () => 0, getDuration: () => 0, getTotalTrackInfo: () => [], getCurrentStreamInfo: () => [] } };
    });
    await page.route(/\/play\/a01$/, async (r) => { await new Promise((ok) => setTimeout(ok, 12000)); await r.continue().catch(() => { /* given up */ }); });
    await enterTv(page);
    await page.goto(T + "#/add"); await page.reload();
    await type(page, "a-url", "http://iptv.test/astra.m3u"); await id(page, "a-save").click();
    await id(page, "c-0").click();
    await expect.poll(() => page.evaluate(() => { const v = document.querySelector("video"); return v ? v.currentTime : 0; }), { timeout: 80000 }).toBeGreaterThan(0.5);
  });
  test("widget: a player that fills its buffer for 14 s is not touched", async ({ page }) => {
    test.setTimeout(90000);
    await page.addInitScript(() => {
      const no = () => { /* nothing */ }, w = window as any;
      let from = 0;
      w.opened = 0;
      w.webapis = { avplay: { open: () => { w.opened++; }, close: no, stop: no, play: () => { from = Date.now(); }, pause: no, seekTo: no, setDisplayRect: no, setDisplayMethod: no, setListener: no, setBufferingParam: no, prepareAsync: (ok: () => void) => setTimeout(ok, 50), getCurrentTime: () => from ? Math.max(0, Date.now() - from - 14000) : 0, getDuration: () => 0, getTotalTrackInfo: () => [], getCurrentStreamInfo: () => [] } };
    });
    await enterTv(page);
    await page.goto(T + "#/add"); await page.reload();
    await type(page, "a-url", "http://iptv.test/astra.m3u"); await id(page, "a-save").click();
    await id(page, "c-0").click();
    await page.waitForTimeout(25000);
    expect(await page.evaluate(() => (window as any).opened)).toBe(1);
    await expect(page.locator(".err.dlg")).toHaveCount(0);
  });
  test("our server repacks nothing when the TV or Astra can do it", async ({ page }) => {
    const packed: string[] = []; page.on("request", (r) => { if (/\/(start|ts)\?/.test(r.url())) packed.push(r.url()); });
    await enterTv(page);
    await page.goto(T + "#/add"); await page.reload();
    await type(page, "a-url", "http://iptv.test/astra.m3u"); await id(page, "a-save").click();
    for (const c of ["c-3", "c-4"]) {
      await id(page, c).click(); await playing(page);
      await page.waitForTimeout(6000); // longer than the check for missing sound
      expect(await sound(page)).toBeGreaterThan(1000);
      await leave(page);
    }
    expect(packed).toEqual([]);
  });
  test("portal: days of guide, archive from the player and back to the channel", async ({ page, request }) => {
    await enterTv(page);
    await id(page, "src").click(); await id(page, "opt-1").click();
    await id(page, "nav-tv").click(); await id(page, "c-0").click(); await playing(page);
    await page.waitForTimeout(5600); // the panel hides
    await page.keyboard.press("ArrowRight");
    const day = page.locator(".sched .chip");
    await expect(day).toHaveCount(11, { timeout: 15000 }); // three days back, today, a week ahead
    await expect(page.locator(".sched .pr.on.now")).toBeVisible();
    await page.keyboard.press("ArrowLeft"); await expect(page.locator(".sched .chip.sel")).toHaveText("Вчера");
    await page.keyboard.press("ArrowDown"); await page.keyboard.press("Enter");
    await playing(page);
    await expect(page.locator(".p-title")).toHaveText("Час 1"); await expect(page.locator(".p-sub")).toContainText("Вчера 01:00");
    await expect.poll(() => sound(page)).toBeGreaterThan(1000);
    await expect(page.locator(".p-time")).toContainText("/ 1:00:00");
    await page.mouse.move(300, 300); await page.mouse.move(420, 320);
    await id(page, "p-next").click(); await expect(page.locator(".p-title")).toHaveText("Час 2"); await playing(page);
    await page.mouse.move(300, 300); await page.mouse.move(420, 320);
    await id(page, "p-live").click(); await expect(page.locator(".p-title")).toHaveText("Портал 7"); await playing(page);
    const asked: string[] = await (await request.get("http://127.0.0.1:4180/arcs")).json();
    expect(asked.some((x) => /^auto \/media\/e\d+\.mpg$/.test(x))).toBe(true);
  });
  test("Xtream: archive in the panel's own time, seeking opens another minute", async ({ page, request }) => {
    const calls = async () => ((await (await request.get("http://127.0.0.1:4180/arcs")).json()) as string[]).filter((x) => x.startsWith("/timeshift/"));
    await enterTv(page);
    await id(page, "nav-tv").click(); await id(page, "c-0").click(); await playing(page);
    await id(page, "p-arch").click(); await expect(page.locator(".sched .pr.on.now")).toBeVisible();
    await page.keyboard.press("ArrowUp"); await page.keyboard.press("Enter"); await playing(page);
    await expect(page.locator(".p-title")).toHaveText("Икс -1");
    const h = Math.floor(Date.now() / 36e5) * 36e5 - 36e5, at = (t: number) => new Date(t + 72e5).toISOString().slice(0, 16).replace("T", ":").replace(/:(\d\d)$/, "-$1");
    expect((await calls()).pop()).toBe(`/timeshift/u/p/60/${at(h)}/11.ts`);
    await page.mouse.move(300, 300); await page.mouse.move(420, 320);
    await id(page, "p-seek").hover(); for (let i = 0; i < 20; i++) await page.keyboard.press("ArrowRight"); // ten minutes on
    await expect.poll(async () => (await calls()).pop(), { timeout: 15000 }).toBe(`/timeshift/u/p/50/${at(h + 6e5)}/11.ts`);
    await playing(page); await expect(page.locator(".p-time")).toContainText("10:");
  });
  test("a big playlist: guide in the background, archive a week back", async ({ page, request }) => {
    test.setTimeout(150000);
    await enterTv(page);
    await page.goto(T + "#/add"); await page.reload();
    await type(page, "a-url", "http://iptv.test/big.m3u"); await id(page, "a-save").click();
    await expect(page.locator(".ch-e").first()).toContainText("Передача", { timeout: 60000 });
    for (let i = 0; i < 12; i++) await page.keyboard.press("ArrowDown");
    await expect(page.locator(".ch.on .ch-e")).toContainText("& ко");
    await id(page, "in-guide").click();
    await expect(page.locator(".pr.on")).toBeVisible();
    await expect.poll(() => page.locator(".days .chip").count()).toBeGreaterThan(10);
    await id(page, "d-1").click(); await page.keyboard.press("Enter"); await playing(page);
    await expect(page.locator(".p-sub")).toContainText("архив");
    const was: string[] = await (await request.get("http://127.0.0.1:4180/arcs")).json();
    expect(was.some((x) => /^archive-\d+-21600\.m3u8$/.test(x))).toBe(true);
    await leave(page); await expect(page.locator(".pr.on")).toBeVisible();
  });
  test("a channel that falls silent goes on by itself", async ({ page, request }) => {
    test.setTimeout(120000);
    await enterTv(page);
    await page.goto(T + "#/add"); await page.reload();
    await type(page, "a-url", "http://iptv.test/astra.m3u"); await id(page, "a-save").click();
    await request.get("http://127.0.0.1:4180/hang-reset"); await id(page, "c-6").click(); await playing(page);
    let played = 0, before = 0, late = 0;
    for (let i = 0; i < 116; i++) {
      await page.waitForTimeout(500);
      const t = await page.evaluate(() => { const v = document.querySelector("video"); return v ? v.currentTime : 0; });
      if (t - before > 0.1 && t - before < 3) { played += t - before; if (i > 86) late += t - before; }
      before = t;
    }
    console.log("silent twice: played", played.toFixed(0), "of 60 s, at the end", late.toFixed(0), "of 14 s");
    expect(late).toBeGreaterThan(9);
  });
  test("an archive that falls silent goes on from the same place", async ({ page, request }) => {
    test.setTimeout(120000);
    await enterTv(page);
    await id(page, "nav-tv").click(); await id(page, "c-0").click(); await playing(page);
    await id(page, "p-arch").click(); await expect(page.locator(".sched .pr.on.now")).toBeVisible();
    await page.keyboard.press("ArrowUp"); await request.get("http://127.0.0.1:4180/arc-hang"); await page.keyboard.press("Enter"); await playing(page);
    const clock = () => page.evaluate(() => { const m = /^(\d+):(\d+)/.exec(document.querySelector(".p-time")!.textContent || ""); return m ? +m[1] * 60 + +m[2] : 0; });
    await expect.poll(clock, { timeout: 90000 }).toBeGreaterThan(16); // the first line gave ten seconds
  });
  test("a channel that is always cut does not make the player hammer the server", async ({ page, request }) => {
    await enterTv(page);
    await page.goto(T + "#/add"); await page.reload();
    await type(page, "a-url", "http://iptv.test/astra.m3u"); await id(page, "a-save").click();
    const count = async () => Number(await (await request.get("http://127.0.0.1:4180/play/hits")).text()), was = await count();
    await id(page, "c-5").click();
    await page.waitForTimeout(30000);
    const hits = await count() - was;
    console.log("opened", hits, "times in 30 s");
    expect(hits).toBeGreaterThan(1); expect(hits).toBeLessThan(16);
  });
  test("an MKV film with AC3 plays, seeks and changes the sound track", async ({ page }) => {
    await enterTv(page);
    await id(page, "nav-movies").click(); await id(page, "v-1").click(); await id(page, "t-play").click(); await playing(page);
    await expect.poll(() => sound(page), { timeout: 15000 }).toBeGreaterThan(1000);
    await expect(page.locator(".p-time")).toContainText("/ 3:00");
    await id(page, "p-seek").hover(); for (let i = 0; i < 4; i++) await page.keyboard.press("ArrowRight");
    await expect.poll(async () => (await page.locator(".p-time").textContent())!.split(" ")[0], { timeout: 20000 }).toMatch(/^2:0[4-9]/);
    await id(page, "p-audio").click(); await expect(page.locator(".opt")).toHaveCount(2); await id(page, "opt-1").click();
    await expect.poll(async () => (await page.locator(".p-time").textContent())!.split(" ")[0], { timeout: 20000 }).toMatch(/^2:(0[8-9]|[1-5])/);
    await page.mouse.move(400, 300); await page.mouse.move(500, 320); // the buttons may have hidden by now
    await id(page, "p-play").click(); await leave(page);
    await expect(id(page, "t-play")).toContainText("Продолжить");
  });
});

// an http page: browsers give it no Web Crypto, so sign-in runs on the JavaScript fallback
test.describe("plain http", () => {
  test.beforeEach(async ({ page }) => {
    await page.addInitScript(() => { Object.defineProperty(Crypto.prototype, "subtle", { get: () => undefined, configurable: true }); });
  });

  test("sign in by password opens encrypted sources", async ({ page }) => {
    await login(page);
    await id(page, "pf-0").click();
    await expect(page.locator(".hero")).toContainText("Икс 1");
    await id(page, "h-play").click(); await playing(page);
  });

  test("sign in with a phone code", async ({ page, request }) => {
    await page.goto(T);
    await expect(page.locator(".code")).toHaveText("ABC-DEF");
    await request.get("/__confirm");
    await expect(page.locator(".person")).toHaveCount(3, { timeout: 15000 });
    await id(page, "pf-1").click();
    await id(page, "src").click();
    await expect(page.locator(".menu")).not.toContainText("нужен вход");
  });
});

// The page served by our own gateway over http, the account behind its https door (here: two local ports).
test.describe("page from our server", () => {
  const H = "http://127.0.0.1:4187/tv/";
  async function loginAt(p: Page) {
    await p.goto(H);
    await id(p, "in-user").click(); await p.keyboard.type("demo");
    await id(p, "in-pass").click(); await p.keyboard.type("demo-pass"); await p.keyboard.press("Enter");
    await expect(p.locator(".person")).toHaveCount(3);
    await id(p, "pf-0").click();
    await expect(p.locator(".hero")).toContainText("Икс 1");
  }

  test("sign in goes through the gateway's door, never through the page's own address", async ({ page }) => {
    const api: string[] = [];
    page.on("request", (r) => { if (r.url().indexOf("/api/") > 0) api.push(new URL(r.url()).origin); });
    await loginAt(page);
    await id(page, "h-play").click(); await playing(page); await leave(page);
    await id(page, "src").click(); await id(page, "opt-1").click();
    await id(page, "nav-tv").click(); await expect(id(page, "c-0")).toContainText("Портал 7");
    await id(page, "c-0").click(); await playing(page);
    expect(Array.from(new Set(api))).toEqual(["http://127.0.0.1:4186"]);
  });

  test("when our door is shut, Cloudflare's opens", async ({ page }) => {
    await page.route("http://127.0.0.1:4186/api/**", (r) => r.abort());
    const api: string[] = [];
    page.on("request", (r) => { if (r.method() !== "OPTIONS" && r.url().indexOf("127.0.0.1:4173/api/") > 0) api.push(r.url()); });
    await loginAt(page);
    expect(api.length).toBeGreaterThan(0);
  });
});
