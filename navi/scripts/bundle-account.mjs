import { readFileSync, writeFileSync } from 'node:fs';

const root = new URL('..', import.meta.url);
const crypto = readFileSync(new URL('account/crypto.mjs', root), 'utf8').replace(/^export /gm, '');
const engine = readFileSync(new URL('account/engine.mjs', root), 'utf8')
    .replace(/^import[\s\S]*?from '\.\/crypto\.mjs';\r?\n/, '')
    .replace(/^export /gm, '')
    .replace('const enc = new TextEncoder();', 'const textEnc = new TextEncoder();')
    .replaceAll('enc.encode', 'textEnc.encode');
const out = `(function () {\n${crypto}\n${engine}\nbootNaviAccount();\n})();\n`;
writeFileSync(new URL('android/app/src/main/assets/tvshell/navi-account.js', root), out);
console.log('navi-account.js', out.length);
