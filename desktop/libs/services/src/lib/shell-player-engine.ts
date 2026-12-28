/**
 * The two full-screen players of the Android shell. `exo` and `mpv` name the
 * one a stream starts in, the other follows when it fails; `*_only` never
 * hands over.
 */
export const SHELL_PLAYER_ENGINES = [
    'exo',
    'mpv',
    'exo_only',
    'mpv_only',
] as const;
export type ShellPlayerEngine = (typeof SHELL_PLAYER_ENGINES)[number];

interface EngineWindow {
    __NAVI_ENGINE__?: string;
    TvShell?: { postMessage(message: string): void };
}

export function shellPlayerEngine(): ShellPlayerEngine {
    const name = (window as unknown as EngineWindow).__NAVI_ENGINE__;
    return SHELL_PLAYER_ENGINES.find((engine) => engine === name) ?? 'exo';
}

export function setShellPlayerEngine(engine: ShellPlayerEngine): void {
    const shell = window as unknown as EngineWindow;
    shell.__NAVI_ENGINE__ = engine;
    shell.TvShell?.postMessage(JSON.stringify(['setPlayerEngine', engine]));
}
