/** Which interface the viewer chose. It belongs to this computer, not to the account. */
export type YaiInterface = 'classic' | 'kit';

const KEY = 'yai-interface';

export function readInterface(): YaiInterface {
    try {
        return localStorage.getItem(KEY) === 'kit' ? 'kit' : 'classic';
    } catch {
        return 'classic';
    }
}

export function writeInterface(value: YaiInterface): void {
    try {
        localStorage.setItem(KEY, value);
    } catch {
        // Without storage the choice lasts until the app closes.
    }
}

/** Kit needs the app's own scheme, so only the desktop app has it. */
export function kitAvailable(): boolean {
    return Boolean((window as { electron?: unknown }).electron);
}
