// Bundles the account engine (navi/account/entry.ts + the desktop engine) for the shell page.
import { createRequire } from 'node:module';
import { fileURLToPath } from 'node:url';
import { join } from 'node:path';

const navi = fileURLToPath(new URL('..', import.meta.url));
const desktop = join(navi, '..', 'desktop');
const { build } = createRequire(join(desktop, 'package.json'))('esbuild');
const out = process.argv[2] || join(navi, 'android/app/src/main/assets/tvshell/navi-account.js');
const shim = (name) => join(navi, 'account/shims', name);
await build({
    entryPoints: [join(navi, 'account/entry.ts')],
    bundle: true,
    format: 'iife',
    platform: 'browser',
    target: 'chrome90',
    minifyWhitespace: true,
    legalComments: 'none',
    outfile: out,
    nodePaths: [join(desktop, 'node_modules')],
    tsconfigRaw: '{"compilerOptions":{"useDefineForClassFields":true}}',
    alias: {
        'node:crypto': shim('node-crypto.js'),
        'node:fs': shim('node-none.js'),
        'node:fs/promises': shim('node-none.js'),
        'node:path': shim('node-none.js'),
        'node:tls': shim('node-none.js'),
        'node:https': shim('node-none.js'),
    },
    external: ['electron'],
    define: { __dirname: '""', 'process.platform': '"android"' },
});
console.log('navi-account.js ready');
