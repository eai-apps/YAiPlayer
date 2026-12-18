/**
 * Process entry of the Electron main process. It becomes
 * `dist/apps/electron-backend/main.js`: the file Electron, `nx serve`, the E2E
 * fixtures and the packaged app launch.
 *
 * It enables the V8 compile cache and only then requires the application
 * bundle, `main.app.js` (built from `main.ts`). V8 writes a code cache for
 * the script being compiled, so a call inside the bundle would leave the
 * bundle itself uncached; only this small file pays the uncached compile.
 * Keep it free of imports beyond `electron`, Node built-ins and the guard
 * helper: anything imported here is compiled before the cache is on.
 */
import { app } from 'electron';
import * as nodeModule from 'node:module';
import { migrateLegacyIptvnatorProfile } from './app/services/migrate-user-data';

migrateLegacyIptvnatorProfile(app);
import {
    enableStartupCompileCache,
    publishCompileCacheOutcome,
    type CompileCacheModule,
} from './app/services/compile-cache';

declare const __non_webpack_require__: NodeJS.Require;

publishCompileCacheOutcome(
    enableStartupCompileCache({
        module: nodeModule as CompileCacheModule,
        // The profile name is already YAiPlayer, and an old iptvnator folder
        // has been copied across when one existed.
        userDataPath: () => app.getPath('userData'),
    })
);

// Resolved next to this file at run time; webpack must not inline it.
__non_webpack_require__('./main.app.js');
