import { Injectable, signal } from '@angular/core';

/**
 * Lets a control outside the programme panel (the Embedded MPV dock, whose
 * native view paints above the page) ask the fullscreen programme guide to
 * open. The panel reacts to every new request.
 */
@Injectable({ providedIn: 'root' })
export class FullscreenProgrammeControl {
    readonly requests = signal(0);

    request(): void {
        this.requests.update((n) => n + 1);
    }
}
