import {
    ChangeDetectionStrategy,
    Component,
    DestroyRef,
    inject,
    signal,
} from '@angular/core';
import { Router } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { KitInterfaceService } from './kit-interface.service';

/**
 * The window has no native title bar: its buttons float over the top corners
 * (top right on Windows/Linux, traffic lights top left on macOS). Kit draws its
 * own bar up there, so it needs a strip of its own, which also drags the window.
 * The strip carries the clearly named way back to the standard look.
 */
@Component({
    selector: 'app-kit-titlebar',
    imports: [TranslatePipe],
    template: `<button type="button" (click)="useStandard()">
        {{ 'KIT.STANDARD' | translate }}
    </button>`,
    styles: `
        :host {
            display: block;
            flex: none;
            height: 36px;
            app-region: drag;
            -webkit-app-region: drag;
        }

        button {
            /* Clear of the macOS window buttons. */
            margin: 5px 0 0 86px;
            height: 26px;
            padding: 0 14px;
            border: 1px solid rgba(255, 255, 255, 0.45);
            border-radius: 13px;
            background: rgba(255, 255, 255, 0.14);
            color: #fff;
            font:
                600 13px/24px system-ui,
                sans-serif;
            cursor: pointer;
            app-region: no-drag;
            -webkit-app-region: no-drag;
        }

        button:hover,
        button:focus-visible {
            background: rgba(255, 255, 255, 0.3);
        }

        :host(.is-hidden) {
            display: none;
        }
    `,
    changeDetection: ChangeDetectionStrategy.OnPush,
    host: { '[class.is-hidden]': 'fullscreen()' },
})
export class KitTitlebarComponent {
    readonly fullscreen = signal(false);
    private readonly kit = inject(KitInterfaceService);
    private readonly router = inject(Router);

    constructor() {
        const bridge = window.electron;
        const apply = (state?: { isFullScreen: boolean }) => {
            if (state) this.fullscreen.set(state.isFullScreen);
        };

        void bridge
            ?.getWindowState?.()
            .then(apply)
            .catch(() => undefined);
        const unsubscribe = bridge?.onWindowStateChange?.(apply);
        inject(DestroyRef).onDestroy(() => unsubscribe?.());
    }

    useStandard(): void {
        this.kit.choose('classic');
        void this.router.navigateByUrl('/workspace');
    }
}
