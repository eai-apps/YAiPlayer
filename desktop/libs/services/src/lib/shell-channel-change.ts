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
