import {
    ChangeDetectionStrategy,
    Component,
    DestroyRef,
    inject,
    signal,
} from '@angular/core';

/**
 * The window has no native title bar: its buttons float over the top corners
 * (top right on Windows/Linux, traffic lights top left on macOS). Kit draws its
 * own bar up there, so it needs a strip of its own, which also drags the window.
 */
@Component({
    selector: 'app-kit-titlebar',
    template: '',
    styles: `
        :host {
            display: block;
            flex: none;
            height: 36px;
            app-region: drag;
            -webkit-app-region: drag;
        }

        :host(.is-hidden) {
            display: none;
        }
    `,
    changeDetection: ChangeDetectionStrategy.OnPush,
    host: { '[class.is-hidden]': 'fullscreen()', 'aria-hidden': 'true' },
})
export class KitTitlebarComponent {
    readonly fullscreen = signal(false);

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
}
