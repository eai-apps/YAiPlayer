// Runs the built APK on an emulator the way a viewer does and fails on the first thing that does not work.
// usage: node android-e2e.mjs <apk> <out folder> <next apk>            everything, then the update to <next apk>
//        node android-e2e.mjs <old apk> <out folder> published <code>  only the update from the published address
import { spawn, spawnSync, execFileSync } from 'node:child_process';
import { createServer } from 'node:http';
import { createHash } from 'node:crypto';
import { copyFileSync, createReadStream, existsSync, mkdirSync, readFileSync, statSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';

const [apk, out, next, publishedCode] = process.argv.slice(2);
const published = next === 'published';
const PKG = 'app.yaiplayer.navi';
const MAIN = `${PKG}/.ui.MainActivity`;
const media = join(out, 'media');
mkdirSync(media, { recursive: true });
const wait = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
const adb = (...args) => execFileSync('adb', args, { encoding: 'utf8', maxBuffer: 64 << 20 });
const sh = (command) => adb('shell', command);
const results = [];
let shots = 0;

function shot(name) {
    const png = execFileSync('adb', ['exec-out', 'screencap', '-p'], { maxBuffer: 64 << 20 });
    writeFileSync(join(out, `${String(++shots).padStart(2, '0')}-${name}.png`), png);
}

/** Artifacts cannot always be fetched: a small picture goes into the log itself. */
function shotToLog(name) {
    shot(name);
    const file = join(out, `${String(shots).padStart(2, '0')}-${name}.png`);
    const small = execFileSync('ffmpeg', ['-loglevel', 'quiet', '-i', file, '-vf', 'scale=960:-1', '-q:v', '7', '-f', 'mjpeg', 'pipe:1'], { maxBuffer: 8 << 20 }).toString('base64');
    for (let i = 0; i < small.length; i += 4000) console.log(`SHOT ${name} ${small.slice(i, i + 4000)}`);
}

async function step(name, run) {
    const started = Date.now();
    try {
        const note = await run();
        results.push({ name, ok: true, note });
        console.log(`OK   ${name}${note ? ` — ${note}` : ''} (${Date.now() - started} ms)`);
    } catch (error) {
        results.push({ name, ok: false, note: error.message });
        console.log(`FAIL ${name} — ${error.message}`);
        await explain();
        // One failure must not fail the next checks.
        for (let i = 0; i < 4 && /NativePlayerActivity|MpvPlayerActivity/.test(sh('dumpsys activity activities | grep -E "ResumedActivity" | head -2')); i++) {
            sh('input keyevent 4');
            await wait(3000);
        }
    }
    try {
        shot(name.replace(/[^\p{L}\p{N}]+/gu, '-'));
    } catch {
        /* the check itself already reported */
    }
}

/** What a person would look at first: the open screen, what was asked for, what the app wrote to the log. */
async function explain() {
    const facts = {
        screen: () => [...sh('uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; cat /sdcard/ui.xml').matchAll(/ text="([^"]+)"/g)].map((m) => m[1]).join(' | ').slice(0, 600),
        install: () => sh('logcat -d -v time | grep -iE "PackageInstaller|INSTALL_FAILED|INSTALL_PARSE" | tail -12'),
        top: () => sh('dumpsys window | grep -E "mCurrentFocus|mFocusedApp"').trim(),
        requests: () => asks.slice(-16).join('\n'),
        page: () => Promise.race([page(`location.pathname + ' | ' + (document.querySelector('.native-stage')?.innerText.replace(/\\n/g, ' ') ?? 'no stage') + ' | focus ' + (document.activeElement?.innerText ?? '').slice(0, 60).replace(/\\n/g, ' ')`), wait(4000)]),
        // The run's files cannot be fetched from every place the log is read: the page goes into the log.
        text: () => Promise.race([page(`document.body.innerText.replace(/\\n+/g, ' | ').slice(0, 900)`), wait(4000)]),
        controls: () => Promise.race([page(`[...document.querySelectorAll('button,a,[role=button]')].map((n) => (n.getBoundingClientRect().width > 0 ? '' : '(hidden) ') + (n.getAttribute('aria-label') || n.innerText.replace(/\\n+/g, ' ')).trim().slice(0, 50)).join(' ; ').slice(0, 1500)`), wait(4000)]),
        picture: () => { shotToLog('why'); return 'SHOT why'; },
        died: () => sh(`logcat -d -v time | grep -E "Killing|has died|lowmemorykiller|Fatal signal|FATAL|Force stopping" | grep -E "${PKG}|webview" | tail -12`),
        mpv: () => sh('logcat -d -v brief | grep -iE "mpv|AndroidRuntime|libav" | grep -vE "ActivityTaskManager|WindowManager|CoreBackPreview|InputManager|Pixel formats|vf:v" | tail -45'),
        log: () => sh(`logcat -d -v brief --pid=$(pidof ${PKG}) | grep -vE "chromium|cr_|OpenGLRenderer|EGL_emulation|gralloc|MediaCodec|CCodec|Codec2|BufferPool|AudioTrack|PipelineWatcher|SurfaceUtils|ReflectedParam|C2Store|DMABUF|ColorUtils|TrafficStats" | tail -25`),
    };
    for (const [name, read] of Object.entries(facts)) {
        try {
            console.log(`     ${name}: ${String(await read()).split('\n').join('\n       ')}`);
        } catch (error) {
            console.log(`     ${name}: ${error.message.slice(0, 200)}`);
        }
    }
}

async function until(check, what, ms = 30_000) {
    const end = Date.now() + ms;
    let last;
    while (Date.now() < end) {
        try {
            last = await check();
            if (last) return last;
        } catch (error) {
            last = error.message;
        }
        await wait(400);
    }
    throw new Error(`${what}: ${typeof last === 'string' ? last : 'not in time'}`);
}

// ─── streams a provider would send ───
const pattern = (freq) => ['-f', 'lavfi', '-i', 'testsrc2=size=640x360:rate=25', '-f', 'lavfi', '-i', `sine=frequency=${freq}`];
const x264 = ['-c:v', 'libx264', '-preset', 'ultrafast', '-pix_fmt', 'yuv420p', '-g', '25'];
const hls = spawn('ffmpeg', ['-loglevel', 'error', '-re', ...pattern(440), ...x264, '-c:a', 'aac', '-f', 'hls', '-hls_time', '2',
    '-hls_list_size', '6', '-hls_flags', 'delete_segments', join(media, 'live.m3u8')], { stdio: 'inherit' });
spawnSync('ffmpeg', ['-loglevel', 'error', '-y', ...pattern(660), '-t', '90', '-c:v', 'wmv2', '-c:a', 'wmav2', join(media, 'film.wmv')], { stdio: 'inherit' });
spawnSync('ffmpeg', ['-loglevel', 'error', '-y', ...pattern(550), '-t', '60', ...x264, '-c:a', 'ac3', '-f', 'mpegts', join(media, 'loop.ts')], { stdio: 'inherit' });
// Sound in a format ExoPlayer does not even list: the channel would play silently.
spawnSync('ffmpeg', ['-loglevel', 'error', '-y', ...pattern(330), '-t', '60', ...x264, '-c:a', 's302m', '-strict', '-2', '-ar', '48000', '-ac', '2', '-f', 'mpegts', join(media, 'pcm.ts')], { stdio: 'inherit' });
const names = ['Канал HLS', 'Канал TS', 'Канал WMV', 'Канал PCM', 'Канал MOLCHIT'];
const nowOn = 'Проверка эфира';
const stamp = (ms) => `${new Date(ms).toISOString().replace(/[-:T]/g, '').slice(0, 14)} +0000`;
writeFileSync(join(media, 'guide.xml'), `<?xml version="1.0" encoding="UTF-8"?><tv>${names.map((name, i) => `<channel id="c${i}"><display-name>${name}</display-name></channel>`).join('')}${names.map((_, i) =>
    [-3, -1, 1, 3].map((h) => `<programme start="${stamp(Date.now() + h * 3600_000)}" stop="${stamp(Date.now() + (h + 2) * 3600_000)}" channel="c${i}"><title>${h === -1 ? nowOn : `Другая передача ${h}`}</title></programme>`).join('')).join('')}</tv>`);
const row = (i, path) => [`#EXTINF:-1 tvg-id="c${i}" group-title="Тест",${names[i]}`, `http://10.0.2.2:18090/${path}`];
const playlist = ['#EXTM3U url-tvg="http://10.0.2.2:18090/guide.xml"', ...row(0, 'live.m3u8'), ...row(1, 'ts'), ...row(2, 'film.wmv'), ...row(3, 'pcm'), ...row(4, 'silent'), ''].join('\n');
if (next && !published) {
    copyFileSync(next, join(media, 'YAiPlayer-Navi.apk'));
    const bytes = readFileSync(next);
    writeFileSync(join(media, 'navi-latest.json'), JSON.stringify({ versionName: 'next', versionCode: 1000, file: 'YAiPlayer-Navi.apk',
        sha256: createHash('sha256').update(bytes).digest('hex'), size: bytes.length, added: ['Проверка'], fixed: [] }));
}
const asks = [];
const requests = [];
const seenAt = {};
const server = createServer((request, response) => {
    const path = new URL(request.url, 'http://x').pathname;
    requests.push(path);
    asks.push(`${new Date().toISOString().slice(14, 23)} ${path} ${(request.headers['user-agent'] ?? '-').slice(0, 24)}`);
    if (asks.length > 60) asks.shift();
    if (path === '/list.m3u') return response.writeHead(200, { 'content-type': 'audio/x-mpegurl' }).end(playlist);
    if (path === '/silent') return response.writeHead(200, { 'content-type': 'video/mp2t' }).flushHeaders(); // answers and sends nothing
    if (path === '/ts' || path === '/pcm') {
        seenAt[path] = Date.now();
        response.writeHead(200, { 'content-type': 'video/mp2t' });
        const feed = spawn('ffmpeg', ['-loglevel', 'quiet', '-re', '-stream_loop', '-1', '-i', join(media, path === '/ts' ? 'loop.ts' : 'pcm.ts'), '-c', 'copy', '-f', 'mpegts', 'pipe:1']);
        feed.stdout.pipe(response);
        response.on('close', () => feed.kill('SIGKILL'));
        return undefined;
    }
    const file = join(media, path.slice(1));
    if (!/^\/[\w.-]+$/.test(path) || !existsSync(file)) return response.writeHead(404).end();
    const size = statSync(file).size;
    const range = /bytes=(\d+)-(\d*)/.exec(request.headers.range ?? '');
    const from = range ? Number(range[1]) : 0;
    const to = range && range[2] ? Number(range[2]) : size - 1;
    response.writeHead(range ? 206 : 200, {
        'content-type': path.endsWith('.m3u8') ? 'application/vnd.apple.mpegurl' : 'application/octet-stream',
        'accept-ranges': 'bytes', 'content-length': to - from + 1,
        ...(range ? { 'content-range': `bytes ${from}-${to}/${size}` } : {}),
    });
    return createReadStream(file, { start: from, end: to }).pipe(response);
}).listen(18090, '0.0.0.0');

// ─── the page inside the app ───
let socket;
let calls = 0;
const pending = new Map();
const lost = new Set();
async function attach() {
    socket?.close();
    await until(() => {
        const pid = sh(`pidof ${PKG}`).trim();
        if (!pid) return false;
        adb('forward', 'tcp:9333', `localabstract:webview_devtools_remote_${pid}`);
        return true;
    }, 'app process');
    const target = await until(async () => {
        const list = await (await fetch('http://127.0.0.1:9333/json')).json();
        return list.find((item) => item.type === 'page' && item.url.startsWith('http://127.0.0.1'));
    }, 'web page of the app', 60_000);
    socket = new WebSocket(target.webSocketDebuggerUrl);
    await new Promise((resolve, reject) => {
        socket.onopen = resolve;
        socket.onerror = () => reject(new Error('devtools socket'));
    });
    socket.onclose = () => {
        for (const give of lost) give(new Error('the app process ended'));
        lost.clear();
    };
    socket.onmessage = ({ data }) => {
        const message = JSON.parse(data);
        pending.get(message.id)?.(message);
        pending.delete(message.id);
    };
}
function page(expression) {
    return new Promise((resolve, reject) => {
        const id = ++calls;
        const timer = setTimeout(() => reject(new Error('page does not answer')), 100_000);
        const give = (error) => {
            clearTimeout(timer);
            reject(error);
        };
        lost.add(give);
        pending.set(id, ({ result, error }) => {
            clearTimeout(timer);
            lost.delete(give);
            if (error) reject(new Error(error.message));
            else if (result.exceptionDetails) reject(new Error(result.exceptionDetails.exception?.description ?? 'page error'));
            else resolve(result.result.value);
        });
        socket.send(JSON.stringify({ id, method: 'Runtime.evaluate', params: { expression, awaitPromise: true, returnByValue: true } }));
    });
}
const press = (text, within = 'body') => until(() => page(`(() => {
    const nodes = [...(document.querySelector(${JSON.stringify(within)}) ?? document.createElement('i')).querySelectorAll('button,a,[role=button]')];
    const shown = nodes.filter((n) => n.getBoundingClientRect().width > 0 && !n.disabled);
    const hit = shown.find((n) => (n.getAttribute('aria-label') ?? '') === ${JSON.stringify(text)}) ?? shown.findLast((n) => n.innerText.includes(${JSON.stringify(text)}));
    hit?.click();
    return !!hit;
})()`), `button "${text}"`);
const top = () => sh('dumpsys activity activities | grep -E "ResumedActivity" | head -2');
const inPlayer = (name) => until(() => top().includes(name), name, 45_000);
const playing = () => until(() => {
    const audio = sh('dumpsys audio | grep -E "u/pid.*state:started|state:started" || true');
    return audio.includes('state:started');
}, 'sound is not playing', 40_000);
/** The slow emulator's own launcher stops answering and its notice takes the keys. */
function clearNotices() {
    const owner = /Application Not Responding: ([\w.]+)/.exec(sh('dumpsys window | grep mCurrentFocus'))?.[1];
    if (!owner) return;
    if (owner === PKG) throw new Error('the app itself stopped answering');
    sh(`am force-stop ${owner}`);
    sh('sleep 2');
}
/** What Android's own screen shows. The reader itself crashes now and then on the emulator. */
function screenXml() {
    for (let i = 0; i < 5; i++) {
        const xml = sh('rm -f /sdcard/ui.xml; uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; cat /sdcard/ui.xml 2>/dev/null || true');
        if (xml.includes('<node')) return xml;
    }
    return '';
}
/** Back to the channel list, wherever the check before ended. */
async function toList() {
    for (let i = 0; i < 4 && !top().includes('MainActivity'); i++) {
        key(4);
        await wait(3000);
    }
    // The dashboard names recently watched channels too: only the list counts.
    const listed = `[...document.querySelectorAll('.channel-list-item')].some((row) => row.innerText.includes('${names[2]}'))`;
    if (await page(listed)) return;
    await press('list.m3u');
    await until(() => page(listed), 'list');
}
/** Taps what the screen of Android itself shows (not the page). */
async function tap(pattern, what, ms = 40_000, wake = () => {}) {
    await until(() => {
        const node = [...screenXml().matchAll(/<node [^>]*>/g)].map(([tag]) => tag).find((tag) =>
            /enabled="true"/.test(tag) && (pattern.test(/ text="([^"]*)"/.exec(tag)?.[1] ?? '') || pattern.test(/ content-desc="([^"]*)"/.exec(tag)?.[1] ?? '')));
        const at = node && /bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"/.exec(node);
        if (!at) {
            wake();
            return false;
        }
        const [x0, y0, x1, y1] = at.slice(1).map(Number);
        sh(`input tap ${(x0 + x1) >> 1} ${(y0 + y1) >> 1}`);
        return true;
    }, what, ms);
}
const installedCode = () => Number(/versionCode=(\d+)/.exec(sh(`dumpsys package ${PKG}`))?.[1]);
async function addPlaylist() {
    // An older version finds the newer one right at its start and asks over everything else.
    for (let i = 0; published && i < 20; i++) {
        const offered = await page(`(() => { const box = document.querySelector('[data-test-id=shell-update-install]')?.closest('mat-dialog-container'); if (!box) return false; [...box.querySelectorAll('button')].find((b) => !b.matches('[data-test-id=shell-update-install]')).click(); return true; })()`);
        if (offered) break;
        await wait(1000);
    }
    await wait(1000);
    await press('Add source').catch(() => press('Добавить источник'));
    await until(() => page(`!!document.querySelector('mat-dialog-container input[type=url]')`), 'address field');
    await page(`(() => { const f = document.querySelector('mat-dialog-container input[type=url]'); f.focus(); f.value = 'http://10.0.2.2:18090/list.m3u'; f.dispatchEvent(new Event('input', { bubbles: true })); })()`);
    await wait(500);
    shot('форма');
    await press('Add source', 'mat-dialog-container').catch(() => press('Добавить источник', 'mat-dialog-container'));
    await until(() => page(`document.body.innerText.includes('${names[1]}')`), 'channels');
}
/** The app finds the new version by itself, downloads it, Android installs it, the viewer's playlist is still there. */
async function updateItself(code) {
    const before = installedCode();
    sh(`appops set ${PKG} REQUEST_INSTALL_PACKAGES allow`);
    preferences({ checkedAt: 0, ...(published ? {} : { manifest: 'http://10.0.2.2:18090/navi-latest.json' }) }, 'navi-update');
    if (published) sh(`am start -W -n ${MAIN}`);
    else await start();
    if (published) await tap(/^(Update|Обновить|Install|Установить)$/i, 'the offer of the new version', 90_000);
    else {
        // The page offers it with the notes; its button starts the download.
        await until(() => page(`document.querySelector('[data-test-id=shell-update-notes]')?.innerText.includes('Проверка')`), 'the offer with the notes', 90_000);
        shot('обновление');
        await page(`document.querySelector('[data-test-id=shell-update-install]').click()`);
    }
    await until(async () => {
        if (installedCode() === code) return true;
        // Android's own question, when it asks one; or the offer itself, when a busy emulator lost the touch.
        await tap(/^(Update|Install|Обновить|Установить)$/i, 'the question of Android', 3000).catch(() => {});
        return false;
    }, 'the new version is installed', 300_000);
    await wait(3000);
    preferences({ webDebug: true });
    await start();
    await until(() => page(`document.body.innerText.includes('list.m3u')`), 'the playlist after the update');
    return `${before} → ${installedCode()}`;
}
const key = (code) => {
    clearNotices();
    sh(`input keyevent ${code}`);
};

function preferences(values, name = 'tvshell') {
    sh(`am force-stop ${PKG}`);
    const file = `/data/data/${PKG}/shared_prefs/${name}.xml`;
    let xml = '';
    try {
        xml = sh(`cat ${file}`);
    } catch {
        /* first start */
    }
    const rows = Object.entries(values).map(([field, value]) => typeof value === 'boolean'
        ? `<boolean name="${field}" value="${value}" />` : typeof value === 'number' ? `<long name="${field}" value="${value}" />` : `<string name="${field}">${value}</string>`);
    const kept = [...xml.matchAll(/^\s*<(?:int|boolean|string|long) name="([^"]+)".*$/gm)].filter((m) => !(m[1] in values)).map((m) => m[0].trim());
    writeFileSync(join(out, 'tvshell.xml'), `<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n${[...kept, ...rows].join('\n')}\n</map>\n`);
    adb('push', join(out, 'tvshell.xml'), '/data/local/tmp/tvshell.xml');
    const owner = sh(`stat -c %U /data/data/${PKG}`).trim();
    sh(`mkdir -p /data/data/${PKG}/shared_prefs && cp /data/local/tmp/tvshell.xml ${file} && chown -R ${owner}:${owner} /data/data/${PKG}/shared_prefs && restorecon -R /data/data/${PKG}/shared_prefs`);
}
/** Android itself may stop the app when a system service it is bound to dies; a crash of the app is reported at the end. */
async function start(attempt = 1) {
    sh(`am start -W -n ${MAIN}`);
    try {
        await attach();
        await until(() => page(`!document.getElementById('initial-splash') && document.querySelector('app-root')?.childElementCount > 0`), 'interface', 60_000);
        await wait(1500);
        await page('1');
    } catch (error) {
        if (attempt === 3) throw error;
        console.log(`     start again: ${error.message}`);
        sh(`am force-stop ${PKG}`);
        await wait(5000);
        await start(attempt + 1);
    }
}

adb('logcat', '-c');
const log = spawn('sh', ['-c', `adb logcat -v time > ${join(out, 'logcat.txt')}`]);
try {
    adb('root');
    await wait(3000);
    adb('wait-for-device');
    // The image's Google services crash on the CI host, and Android stops every app whose page asked them for a font.
    sh('pm disable-user --user 0 com.google.android.gms || true');
    // System notices would take the keys meant for the app.
    sh('settings put secure immersive_mode_confirmations confirmed; settings put global hide_error_dialogs 1');
    adb('install', '-r', '-g', apk);
    await wait(20_000); // the launcher finishes its first start
    clearNotices();

    await step('первый запуск', async () => {
        sh(`am start -W -n ${MAIN}`);
        await wait(6000);
        preferences({ webDebug: true });
        await start();
        return page('navigator.userAgent.match(/Chrome\\/[\\d.]+/)?.[0]');
    });
    if (published) {
        await step('плейлист по ссылке', addPlaylist);
        await step(`обновление с опубликованного адреса`, () => updateItself(Number(publishedCode)));
    } else {
    await step('страница не считает себя компьютером', async () => {
        const facts = await page('JSON.stringify([typeof window.electron, typeof window.yaiShellAccount, window.__NAVI_DEVICE_KIND__, window.__NAVI_VERSION__, window.yaiplayerAndroidPlaybackEnabled])');
        const [electron, account, kind, version, native] = JSON.parse(facts);
        if (electron !== 'undefined' || account !== 'function' || kind !== 'phone' || !/^\d/.test(version) || native !== true) throw new Error(facts);
        return facts;
    });
    await step('сервер аккаунта отвечает', async () => {
        // A login that does not exist: the server must answer with its own refusal, not a network error.
        const status = await page(`window.yaiShellAccount({ cmd: 'login', login: 'navi-ci-check-${Date.now()}', password: 'not-a-password' }).then(JSON.stringify)`);
        const code = JSON.parse(status).error?.code;
        if (!code || code === 'network') throw new Error(`${status}\n${await page('window.__naviAccountLog()')}`);
        return code;
    });
    await step('код и QR для входа', async () => {
        const status = JSON.parse(await page(`window.yaiShellAccount({ cmd: 'pairStart' }).then(JSON.stringify)`));
        await page(`window.yaiShellAccount({ cmd: 'pairCancel' }).then(() => 1)`);
        if (!status.pair?.code || !status.pair.qrDataUrl.startsWith('data:image/png')) throw new Error(JSON.stringify(status).slice(0, 300));
    });
    await step('плейлист по ссылке', async () => {
        await addPlaylist();
    });
    await step('программа передач из плейлиста', async () => {
        await until(() => page(`document.body.innerText.includes('${nowOn}')`), 'the programme on now', 90_000);
    });
    await step('канал HLS в ExoPlayer', async () => {
        await press(names[0]);
        await inPlayer('NativePlayerActivity');
        await playing();
    });
    await step('следующий канал с пульта', async () => {
        const before = requests.filter((path) => path === '/ts').length;
        const player = /ActivityRecord\{(\w+)[^}]*NativePlayerActivity/.exec(top())?.[1];
        clearNotices();
        const pressed = Date.now();
        sh('input keyevent 167'); // CH-: down the list, as in YAiPlayer
        await until(() => requests.filter((path) => path === '/ts').length > before, 'second channel was not asked for');
        await inPlayer('NativePlayerActivity');
        const took = `${seenAt['/ts'] - pressed} ms from key to stream`;
        if (/ActivityRecord\{(\w+)[^}]*NativePlayerActivity/.exec(top())?.[1] !== player) throw new Error('the player was closed and opened again');
        await playing();
        // Back up and down again without leaving the player.
        const again = requests.filter((path) => path === '/live.m3u8').length;
        sh('input keyevent 166');
        await until(() => requests.filter((path) => path === '/live.m3u8').length > again, 'first channel again');
        await wait(1500);
        sh('input keyevent 167');
        await until(() => requests.filter((path) => path === '/ts').length > before + 1, 'second channel again');
        await playing();
        key(23);
        await wait(700);
        return took;
    });
    await step('кнопки плеера', async () => {
        clearNotices();
        // The card hides after six seconds and reading the screen can take longer: OK brings it back.
        await until(() => {
            if (screenXml().includes(names[1])) return true;
            key(23);
            return false;
        }, 'no channel name in the player', 60_000);
        shotToLog('player-phone');
    });
    await step('назад к списку', async () => {
        if (!top().includes('MainActivity')) key(4);
        await wait(300);
        if (!top().includes('MainActivity')) key(4);
        await inPlayer('MainActivity');
        await until(() => page(`document.body.innerText.includes('${names[2]}')`), 'list');
    });
    await step('кнопка второго плеера', async () => {
        await toList();
        await press(names[1], '.channel-list-item.active'); // the channel chosen before opens again
        await inPlayer('NativePlayerActivity');
        await playing();
        // The controls hide by themselves: a touch on the picture brings them back.
        // Reading the screen takes seconds here, so they may be gone again by the time of the press.
        await until(async () => {
            if (top().includes('MpvPlayerActivity')) return true;
            await tap(/^(Open in MPV|Открыть в MPV)$/i, 'button MPV', 30_000, () => sh('input tap 540 300')).catch(() => {});
            for (let i = 0; i < 8 && !top().includes('MpvPlayerActivity'); i++) await wait(2000);
            return top().includes('MpvPlayerActivity');
        }, 'MpvPlayerActivity after the press', 150_000);
        await playing();
        key(4);
        await inPlayer('MainActivity');
    });
    await step('нет звука в ExoPlayer: MPV сам', async () => {
        await toList();
        await press(names[3]);
        await until(() => seenAt['/pcm'], 'the channel was not asked for');
        const asked = seenAt['/pcm'];
        await until(() => seenAt['/pcm'] > asked, 'the second player did not ask for it', 15_000);
        const took = seenAt['/pcm'] - asked;
        await inPlayer('MpvPlayerActivity');
        await playing();
        key(4);
        await inPlayer('MainActivity');
        await wait(1500);
        const before = requests.filter((path) => path === '/pcm').length;
        await press(names[3], '.channel-list-item.active');
        await inPlayer('MpvPlayerActivity');
        // The engine of the last visit closes first, its sound may still be listed meanwhile.
        await until(() => requests.filter((path) => path === '/pcm').length > before, 'the remembered player did not ask for it');
        await wait(2500);
        await playing();
        const opened = requests.filter((path) => path === '/pcm').length - before;
        // Channel up from MPV: the first engine takes over again without the list in between.
        sh('input keyevent 166');
        await wait(4000);
        key(4);
        await inPlayer('MainActivity');
        if (opened !== 1) throw new Error(`the second time it was opened ${opened} times`);
        return `${took} ms until MPV, then at once`;
    });
    await step('канал, который молчит', async () => {
        await toList();
        const started = Date.now();
        await press(names[4]);
        await until(() => requests.includes('/silent'), 'the channel was not asked for');
        await until(() => top().includes('MpvPlayerActivity'), 'the second player did not take over', 40_000);
        const second = Date.now() - started;
        await until(() => top().includes('MainActivity'), 'the player never gave up', 70_000);
        await until(() => page(`!!document.querySelector('.native-stage button')`), 'the page offers to try again', 10_000);
        return `second player after ${second} ms, an answer after ${Date.now() - started} ms`;
    });
    await step('выбор плеера: сначала MPV', async () => {
        await page(`window.TvShell.postMessage(JSON.stringify(['setPlayerEngine', 'mpv']))`);
        await wait(700);
        await toList();
        await press(names[0]);
        await inPlayer('MpvPlayerActivity');
        await playing();
        key(4);
        await inPlayer('MainActivity');
        const kept = sh(`cat /data/data/${PKG}/shared_prefs/tvshell.xml`);
        await page(`window.TvShell.postMessage(JSON.stringify(['setPlayerEngine', 'exo']))`);
        await wait(700);
        if (!/>mpv</.test(kept)) throw new Error('the choice is not stored');
    });
    await step('формат не для ExoPlayer идёт в MPV', async () => {
        await toList();
        await press(names[2]);
        await inPlayer('MpvPlayerActivity');
        await playing();
        await wait(1500);
    });
    await step('выход из MPV', async () => {
        key(4);
        await inPlayer('MainActivity');
    });
    await step('плейлист остаётся после перезапуска', async () => {
        sh(`am force-stop ${PKG}`);
        await start();
        await until(() => page(`document.body.innerText.includes('list.m3u')`), 'saved playlist');
        await press('list.m3u').catch(() => {});
        await until(() => page(`document.body.innerText.includes('${nowOn}')`), 'the stored guide');
    });
    await step('настройки устройства', async () => {
        await page(`window.TvShell.postMessage(JSON.stringify(['openSettings']))`);
        await inPlayer('SettingsActivity');
        key(4);
    });
    await step('телевизор: запуск', async () => {
        sh('wm size 1920x1080; wm density 320; settings put system accelerometer_rotation 0; settings put system user_rotation 0');
        await wait(5000); // the system redraws itself for the new screen
        preferences({ webDebug: true, layoutMode: 'TV' });
        await start();
        const facts = JSON.parse(await page('JSON.stringify([window.__NAVI_DEVICE_KIND__, innerWidth, innerHeight])'));
        if (facts[0] !== 'tv' || Math.abs(facts[1] - 1280) > 4) throw new Error(JSON.stringify(facts));
        if (await page('document.documentElement.scrollWidth > innerWidth + 2 || document.documentElement.scrollHeight > innerHeight + 2')) throw new Error('the page is larger than the screen');
        return facts.join(' ');
    });
    await step('телевизор: пульт ходит по меню', async () => {
        const seen = new Set();
        for (const code of [21, 21, 20, 20, 19]) {
            key(code);
            await wait(500);
            seen.add(await page(`document.activeElement?.getAttribute('aria-label') || document.activeElement?.innerText?.slice(0, 40) || ''`));
        }
        if (seen.size < 3) throw new Error([...seen].join(' | '));
        return [...seen].join(' | ');
    });
    await step('телевизор: плеер', async () => {
        await toList();
        await press(names[1]);
        await until(() => /NativePlayerActivity|MpvPlayerActivity/.test(top()), 'player', 45_000);
        await playing();
        key(23);
        await wait(1200);
        shotToLog('player-tv');
        // One press of Back leaves the player, two more reach the question about leaving the app.
        key(4);
        await inPlayer('MainActivity');
        await wait(1500);
        key(4);
        await until(() => page(`!!document.activeElement?.closest('.app-rail')`), 'the menu after Back', 8000);
        shotToLog('menu-tv');
    });
    if (next) await step('приложение обновляет себя само', () => updateItself(1000));
    }
} finally {
    hls.kill('SIGKILL');
    log.kill();
    server.close();
    socket?.close();
}
const crash = sh('logcat -d -b crash').split('\n').filter((line) => line.includes(PKG)).slice(0, 5);
if (crash.length) results.push({ name: 'без вылетов', ok: false, note: crash.join('\n') });
writeFileSync(join(out, 'result.json'), JSON.stringify(results, null, 2));
const failed = results.filter((item) => !item.ok);
console.log(`\n${results.length - failed.length} of ${results.length} passed`);
process.exit(failed.length ? 1 : 0);
