import { computed, signal } from '@angular/core';
import type { ElectronBridgeAppUpdateStatus } from '@iptvnator/shared/interfaces';

export interface ShellUpdateNotes {
    added?: string[];
    changed?: string[];
    fixed?: string[];
}

interface ShellUpdateState {
    status: ElectronBridgeAppUpdateStatus['status'];
    latestVersion?: string;
    percent?: number;
    error?: string;
    notes?: ShellUpdateNotes;
    /** Found by itself, not asked for: the page offers it. */
    offer?: boolean;
}

interface UpdateWindow {
    __naviUpdate?: ShellUpdateState;
    TvShell?: { postMessage(message: string): void };
}

const shell = () => window as unknown as UpdateWindow;
const state = signal<ShellUpdateState | null>(null);
let listening = false;

function tell(action: 'state' | 'check' | 'download' | 'shown'): void {
    shell().TvShell?.postMessage(JSON.stringify(['appUpdate', action]));
}

/** The Android shell (Navi) updates itself; the page only shows it and presses its buttons. */
export function startShellUpdates(onOffer?: () => void): boolean {
    if (typeof window === 'undefined' || !shell().TvShell) return false;
    if (onOffer) offers.add(onOffer);
    if (listening) return true;
    listening = true;
    const read = () => {
        const next = shell().__naviUpdate;
        if (!next) return;
        state.set(next);
        if (!next.offer) return;
        tell('shown');
        offers.forEach((show) => show());
    };
    window.addEventListener('yai-app-update', read);
    if (shell().__naviUpdate) read();
    else tell('state');
    return true;
}
const offers = new Set<() => void>();

export const checkShellUpdate = () => tell('check');
export const downloadShellUpdate = () => tell('download');
export const shellUpdateNotes = computed(() => state()?.notes ?? null);

/** The same shape the desktop updater reports, so one screen shows both. */
export function shellUpdateStatus(
    currentVersion: string
): ElectronBridgeAppUpdateStatus | null {
    const current = state();
    if (!listening) return null;
    return {
        status: current?.status ?? 'idle',
        currentVersion,
        latestVersion: current?.latestVersion,
        error: current?.error,
        ...(current?.status === 'downloading'
            ? { progress: { percent: current.percent ?? 0 } as never }
            : {}),
        supportedSelfUpdate: true,
        manualDownloadUrl: '',
        channel: 'stable',
        installedChannel: 'stable',
    };
}

/** What this installed version brought. */
export async function ownShellNotes(): Promise<ShellUpdateNotes | null> {
    try {
        const response = await fetch('/navi-changelog.json');
        return response.ok ? ((await response.json()) as ShellUpdateNotes) : null;
    } catch {
        return null;
    }
}
