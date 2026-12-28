import type { ElectronBridgeApi } from '@iptvnator/shared/interfaces';

export type YaiAccountBridge = ElectronBridgeApi['yaiAccount'];

type Listener = () => void;
const listeners = new Set<Listener>();

/** Lets the account sync notice a favorite change that does not touch the playlist document. */
export function onYaiAccountTouch(listener: Listener): () => void {
    listeners.add(listener);
    return () => listeners.delete(listener);
}

export function notifyYaiAccountTouch(): void {
    for (const listener of listeners) listener();
}

/**
 * The account commands of this build: the desktop preload, or the script the
 * Android shell (Navi) adds to the page. The shell must not create
 * `window.electron`: every runtime check would then take the Electron path.
 */
export function yaiAccountBridge(): YaiAccountBridge | undefined {
    if (typeof window === 'undefined') return undefined;
    const shell = window as unknown as { yaiShellAccount?: YaiAccountBridge };
    const bridge = window.electron?.yaiAccount ?? shell.yaiShellAccount;
    return typeof bridge === 'function' ? bridge : undefined;
}
