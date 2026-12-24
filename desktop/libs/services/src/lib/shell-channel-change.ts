import { DestroyRef, inject, signal } from '@angular/core';

const EVENT = 'yai-shell-channel-change';

export type ShellChannelDirection = 'up' | 'down';

/**
 * Channel up/down pressed in the Android shell's full-screen player. The live
 * layouts answer it the way they answer the desktop remote control.
 */
export function requestShellChannelChange(direction: ShellChannelDirection): void {
    window.dispatchEvent(new CustomEvent(EVENT, { detail: direction }));
}

export function onShellChannelChange(
    listener: (direction: ShellChannelDirection) => void
): () => void {
    const handle = (event: Event) => {
        const direction = (event as CustomEvent<unknown>).detail;
        if (direction === 'up' || direction === 'down') listener(direction);
    };
    window.addEventListener(EVENT, handle);
    return () => window.removeEventListener(EVENT, handle);
}

interface StageCloser {
    canClose: () => boolean;
    close: () => void;
}
const closers = signal<readonly StageCloser[]>([]);

/** The page around the full-screen player can be left (a film, a channel picked from the overview). */
export function shellStageClosable(): boolean {
    return closers().some((closer) => closer.canClose());
}

export function closeShellStage(): boolean {
    const closer = closers().find((item) => item.canClose());
    closer?.close();
    return !!closer;
}

/** Injection context. The shell's Back and the stage's close button use it. */
export function provideShellStageClose(canClose: () => boolean, close: () => void): void {
    const closer = { canClose, close };
    closers.update((list) => [closer, ...list]);
    (window as unknown as { __yaiCloseStage?: () => boolean }).__yaiCloseStage =
        closeShellStage;
    inject(DestroyRef).onDestroy(() =>
        closers.update((list) => list.filter((item) => item !== closer))
    );
}
