import { readdirSync, readFileSync, statSync, mkdtempSync, rmSync } from 'node:fs';
import { join, basename } from 'node:path';
import { tmpdir } from 'node:os';
import { spawnSync } from 'node:child_process';

const word = (...codes) => String.fromCharCode(...codes);
const needles = [
    [105, 112, 116, 118, 110, 97, 116, 111, 114],
    [52, 103, 114, 97, 121],
    [115, 112, 111, 110, 115, 111, 114],
    [100, 111, 110, 97, 116, 101],
    [107, 111, 45, 102, 105],
    [112, 97, 121, 112, 97, 108],
    [112, 97, 116, 114, 101, 111, 110],
    [98, 117, 121, 109, 101, 97, 99, 111, 102, 102, 101, 101],
].map((codes) => word(...codes));

function allowed(name) {
    return /license|notice/i.test(basename(name));
}

function scan(dir, hits) {
    for (const name of readdirSync(dir)) {
        const path = join(dir, name);
        if (statSync(path).isDirectory()) {
            scan(path, hits);
            continue;
        }
        if (allowed(path)) continue;
        const raw = readFileSync(path);
        const text = raw.toString('latin1').toLowerCase();
        for (const needle of needles) {
            if (text.includes(needle)) hits.push(`${path} [${needle}]`);
        }
    }
}

const hits = [];
for (const target of process.argv.slice(2)) {
    if (target.endsWith('.apk')) {
        const dir = mkdtempSync(join(tmpdir(), 'navi-apk-'));
        const unpacked = spawnSync('unzip', ['-q', target, '-d', dir], { stdio: 'inherit' });
        if (unpacked.status !== 0) process.exit(unpacked.status || 1);
        scan(dir, hits);
        rmSync(dir, { recursive: true, force: true });
    } else {
        scan(target, hits);
    }
}
if (hits.length) {
    console.error(hits.join('\n'));
    process.exit(1);
}
console.log('branding clean');
