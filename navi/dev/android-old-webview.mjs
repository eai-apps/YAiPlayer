// An old box: Android 9 with the WebView of the system image (Chromium 6x). The app must say how to
// switch the WebView and open the settings for it, instead of a bare load error.
// usage: node android-old-webview.mjs <apk> <out folder>
import { execFileSync } from 'node:child_process';
import { mkdirSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';

const [apk, out] = process.argv.slice(2);
const PKG = 'app.yaiplayer.navi';
mkdirSync(out, { recursive: true });
const wait = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
const adb = (...args) => execFileSync('adb', args, { encoding: 'utf8', maxBuffer: 64 << 20 });
const sh = (command) => adb('shell', command);
const screen = () => [...sh('uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; cat /sdcard/ui.xml').matchAll(/ text="([^"]+)"/g)].map((m) => m[1]).join(' | ');
const top = () => sh('dumpsys window | grep -E "mCurrentFocus"').trim();

function shot(name) {
    const file = join(out, `${name}.png`);
    writeFileSync(file, execFileSync('adb', ['exec-out', 'screencap', '-p'], { maxBuffer: 64 << 20 }));
    const small = execFileSync('ffmpeg', ['-loglevel', 'quiet', '-i', file, '-vf', 'scale=960:-1', '-q:v', '7', '-f', 'mjpeg', 'pipe:1'], { maxBuffer: 8 << 20 }).toString('base64');
    for (let i = 0; i < small.length; i += 4000) console.log(`SHOT ${name} ${small.slice(i, i + 4000)}`);
}

async function until(check, what) {
    const end = Date.now() + 60_000;
    let last = '';
    while (Date.now() < end) {
        try {
            last = check();
            if (last.ok) return;
        } catch (error) {
            last = { text: error.message };
        }
        await wait(1500);
    }
    throw new Error(`${what}: ${last.text ?? ''}`);
}

// The density of the owner's box.
sh('wm density 240');
adb('install', '-r', apk);
console.log(sh('dumpsys webviewupdate | grep -i "current webview" || true').trim());
sh(`am start -n ${PKG}/.ui.MainActivity`);
await until(() => {
    const text = screen();
    return { ok: text.includes('WebView implementation') && text.includes('Choose WebView'), text };
}, 'the instructions are not on the screen');
shot('old-webview');
console.log('OK   the instructions and the buttons are on the screen');

// The first key of a remote leaves touch mode (the emulator starts in it, a box does not); then OK
// presses the focused button, which opens the system chooser.
sh('input keyevent 19');
await wait(1500);
shot('focused');
sh('input keyevent 23');
await until(() => {
    const text = top();
    return { ok: text.includes('com.android.settings'), text };
}, 'OK did not open the WebView settings').catch((error) => {
    console.log(sh('logcat -d -v brief | grep -E "YAiPlayer|NaviShell|no screen for|START u0|ActivityNotFound|SecurityException|AndroidRuntime" | tail -30'));
    shot('failed');
    throw error;
});
shot('webview-settings');
console.log(`OK   OK opens the system settings — ${top()}`);
