// Opens the Navi page on the local stand the way the Android shell does.
import { createRequire } from 'node:module';
import { fileURLToPath } from 'node:url';
import { join } from 'node:path';

const root = fileURLToPath(new URL('../..', import.meta.url));
const { chromium } = createRequire(join(root, 'desktop/package.json'))('@playwright/test');
const ACCOUNT = 'http://127.0.0.1:18099';
const work = process.env.NAVI_WORK || '/tmp/navi';

export async function open(kind = 'phone', options = {}) {
    const browser = await chromium.launch({
        executablePath: process.env.CHROME || '/usr/bin/google-chrome',
        args: ['--no-proxy-server', '--no-sandbox'],
    });
    const tv = kind === 'tv';
    const context = await browser.newContext({
        viewport: tv ? { width: 1280, height: 720 } : options.viewport ?? { width: 393, height: 851 },
        deviceScaleFactor: tv ? 1.5 : 2,
        isMobile: !tv,
        hasTouch: !tv,
        locale: options.locale ?? 'ru-RU',
    });
    const native = [];
    const problems = [];
    await context.exposeBinding('__native', async ({ page }, name, raw) => {
        const message = JSON.parse(raw);
        if (name === 'TvShell') {
            native.push(message);
            return;
        }
        let reply;
        try {
            const response = await fetch(ACCOUNT + message.path, {
                method: message.method,
                headers: {
                    'content-type': 'application/json',
                    'x-yai-client': message.client,
                    ...(message.authorization ? { authorization: message.authorization } : {}),
                },
                body: message.method === 'GET' || message.method === 'DELETE' ? undefined : message.body || '{}',
            });
            reply = { ok: true, status: response.status, body: await response.text() };
        } catch (error) {
            reply = { ok: false, error: error.name };
        }
        // Android quotes the id: it always comes back as text.
        await page.evaluate(([id, value]) => window.__naviHttpDone?.(id, value), [String(message.id), reply]).catch(() => {});
    });
    await context.addInitScript(() => {
        window.yaiplayerAndroidPlaybackEnabled = true;
        window.yaiplayerAndroidScopedCheckpoints = true;
        window.TvShell = { postMessage: (raw) => window.__native('TvShell', raw) };
        window.NaviHttp = { postMessage: (raw) => window.__native('NaviHttp', raw) };
    });
    const page = await context.newPage();
    page.on('pageerror', (error) => problems.push(`pageerror ${error.message.slice(0, 300)}`));
    page.on('console', (message) => {
        if (message.type() === 'error') problems.push(`console ${message.text().slice(0, 300)}`);
    });
    page.on('response', (response) => {
        if (response.status() >= 400) problems.push(`http ${response.status()} ${response.url().slice(0, 140)}`);
    });
    const base = `http://127.0.0.1:${tv ? 18082 : 18081}`;
    await page.goto(options.path ? base + options.path : base);
    await page.waitForTimeout(options.wait ?? 2500);
    let count = 0;
    const shot = async (name) => {
        const file = `${work}/shots/${options.tag ?? ''}${kind}-${String(++count).padStart(2, '0')}-${name}.png`;
        await page.screenshot({ path: file });
        return file;
    };
    return { browser, context, page, native, problems, shot, base };
}

/** What a finger or a remote can press on the current screen. */
export function controls(page) {
    return page.evaluate(() =>
        [...document.querySelectorAll('button,a[href],[role=button],[role=tab],[role=menuitem],input,select')]
            .filter((el) => {
                const r = el.getBoundingClientRect();
                return r.width > 0 && r.height > 0 && getComputedStyle(el).visibility !== 'hidden';
            })
            .map((el) => {
                const r = el.getBoundingClientRect();
                const name = el.getAttribute('aria-label') || el.innerText?.trim().replace(/\s+/g, ' ') || el.getAttribute('placeholder') || el.title || el.type;
                return `${Math.round(r.width)}x${Math.round(r.height)}@${Math.round(r.left)},${Math.round(r.top)} ${el.tagName.toLowerCase()} ${name?.slice(0, 60)}`;
            })
    );
}
