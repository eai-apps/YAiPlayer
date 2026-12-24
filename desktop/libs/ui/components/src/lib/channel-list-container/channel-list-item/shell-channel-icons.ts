import { signal } from '@angular/core';

/**
 * Channel pictures of the Android shell (Navi) for rows without a working one.
 * The shell keeps a list from the reserve guides; rows ask by name, in batches,
 * and only while they exist. Elsewhere this answers null and does nothing.
 */
const known = signal<ReadonlyMap<string, string | null>>(new Map());
const wanted = new Set<string>();
const inShell = typeof window !== 'undefined' && 'TvShell' in window;
const RETRY_MS = 15_000;
const MAX_TRIES = 12;
let timer: ReturnType<typeof setTimeout> | undefined;
let tries = 0;

export function shellChannelIcon(name: string): string | null {
    if (!inShell || !name) return null;
    const answer = known().get(name);
    if (answer === undefined && !wanted.has(name)) {
        wanted.add(name);
        timer ??= setTimeout(ask, 120);
    }
    return answer ?? null;
}

async function ask(): Promise<void> {
    timer = undefined;
    const names = [...wanted].slice(0, 200);
    if (!names.length) return;
    try {
        const response = await fetch('/api/icons', {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify(names),
        });
        if (!response.ok) return;
        const { ready, icons } = (await response.json()) as {
            ready: boolean;
            icons: Record<string, string>;
        };
        const next = new Map(known());
        let changed = false;
        for (const name of names) {
            const icon = icons[name];
            // Unknown names stay wanted until the list has arrived.
            if (!icon && !ready) continue;
            next.set(name, icon ?? null);
            wanted.delete(name);
            changed = true;
        }
        if (changed) known.set(next);
        if (!ready && ++tries > MAX_TRIES) return;
        if (wanted.size) timer ??= setTimeout(ask, ready ? 120 : RETRY_MS);
    } catch {
        // The rows keep the plain sign.
    }
}
