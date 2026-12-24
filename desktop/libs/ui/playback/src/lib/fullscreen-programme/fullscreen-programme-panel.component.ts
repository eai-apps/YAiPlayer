import { NgTemplateOutlet } from '@angular/common';
import {
    ChangeDetectionStrategy,
    Component,
    OnDestroy,
    ViewEncapsulation,
    computed,
    effect,
    inject,
    input,
    signal,
} from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatTooltipModule } from '@angular/material/tooltip';
import { TranslatePipe } from '@ngx-translate/core';
import { EmbeddedMpvOverlayVisibilityService } from '../embedded-mpv-player/embedded-mpv-overlay-visibility.service';
import { FullscreenProgrammeControl } from './fullscreen-programme-control.service';
import { ControlsFullscreen } from '../player-controls/controls-fullscreen';
import {
    FULLSCREEN_PROGRAMME,
    type FullscreenProgrammeContext,
} from './fullscreen-programme.model';

const BUTTON_IDLE_MS = 2800;

/**
 * "Programme" button and slide-in guide inside the fullscreen surface.
 * Rendered by the web player view next to the channel panel; without a
 * {@link FULLSCREEN_PROGRAMME} provider nothing renders.
 */
@Component({
    selector: 'app-fullscreen-programme-panel',
    imports: [
        MatButtonModule,
        MatIconModule,
        MatTooltipModule,
        NgTemplateOutlet,
        TranslatePipe,
    ],
    changeDetection: ChangeDetectionStrategy.OnPush,
    encapsulation: ViewEncapsulation.None,
    host: { class: 'fullscreen-programme-host' },
    template: `
        @if (active()) {
            @if (open()) {
                <div
                    class="fsp__scrim"
                    aria-hidden="true"
                    (click)="hide()"
                ></div>
            } @else if (buttonVisible() && buttonEnabled()) {
                <button
                    type="button"
                    mat-icon-button
                    class="fsp__button"
                    data-test-id="fullscreen-programme-button"
                    [matTooltip]="'EPG.FULLSCREEN.PROGRAMME' | translate"
                    [attr.aria-label]="'EPG.FULLSCREEN.PROGRAMME' | translate"
                    (click)="show()"
                >
                    <mat-icon>event_note</mat-icon>
                </button>
            }
            <aside
                class="fsp dark-theme"
                [class.fsp--open]="open()"
                role="dialog"
                [attr.aria-hidden]="!open()"
                [attr.inert]="open() ? null : ''"
                (wheel)="$event.stopPropagation()"
                (keydown)="$event.stopPropagation()"
            >
                <header class="fsp__header">
                    <h2 class="fsp__title">
                        {{
                            title() || ('EPG.FULLSCREEN.PROGRAMME' | translate)
                        }}
                    </h2>
                    <button
                        type="button"
                        mat-icon-button
                        [matTooltip]="'EPG.FULLSCREEN.CLOSE' | translate"
                        [attr.aria-label]="'EPG.FULLSCREEN.CLOSE' | translate"
                        (click)="hide()"
                    >
                        <mat-icon>close</mat-icon>
                    </button>
                </header>
                <div class="fsp__body">
                    @if (template(); as tpl) {
                        <ng-container
                            *ngTemplateOutlet="tpl; context: context"
                        />
                    }
                </div>
            </aside>
        }
    `,
    styles: `
        .fullscreen-programme-host {
            display: contents;
        }
        .fsp__button.mat-mdc-icon-button {
            position: absolute;
            top: 14px;
            right: 14px;
            z-index: 7;
            color: #fff;
            background: rgba(12, 16, 23, 0.72);
            backdrop-filter: blur(14px);
        }
        .fsp__scrim {
            position: absolute;
            inset: 0;
            z-index: 8;
        }
        .fsp {
            position: absolute;
            top: 0;
            right: 0;
            bottom: 0;
            z-index: 9;
            display: flex;
            flex-direction: column;
            width: min(480px, 92vw);
            color: #fff;
            background: rgba(10, 15, 14, 0.96);
            box-shadow: -8px 0 28px rgba(0, 0, 0, 0.45);
            transform: translateX(100%);
            transition: transform 180ms ease-out;
        }
        .fsp--open {
            transform: translateX(0);
        }
        .fsp__header {
            display: flex;
            align-items: center;
            justify-content: space-between;
            gap: 8px;
            padding: 10px 8px 10px 16px;
        }
        .fsp__title {
            margin: 0;
            overflow: hidden;
            font-size: 15px;
            font-weight: 600;
            text-overflow: ellipsis;
            white-space: nowrap;
        }
        .fsp__body {
            flex: 1 1 auto;
            min-height: 0;
            overflow: hidden;
        }
        .fsp__body > * {
            display: block;
            height: 100%;
        }
    `,
})
export class FullscreenProgrammePanelComponent implements OnDestroy {
    private readonly host = inject(FULLSCREEN_PROGRAMME, { optional: true });

    readonly stage = input<HTMLElement | null>(null);
    readonly enabled = input(true);
    /** The corner button needs DOM space above the video: off for the
     *  native-view MPV, which opens the guide from its own dock instead. */
    readonly buttonEnabled = input(true);
    private readonly control = inject(FullscreenProgrammeControl);

    readonly open = signal(false);
    private readonly mpvOverlay = inject(EmbeddedMpvOverlayVisibilityService);
    readonly buttonVisible = signal(false);
    private idleTimer: ReturnType<typeof setTimeout> | null = null;

    private readonly fullscreen = new ControlsFullscreen(
        () => this.stage(),
        () => {
            if (!this.fullscreen.isFullscreen()) this.hide();
        }
    );

    readonly template = computed(() => this.host?.programmeTemplate() ?? null);
    readonly title = computed(() => this.host?.programmeTitle?.() ?? '');
    readonly active = computed(
        () =>
            this.enabled() &&
            (this.fullscreen.isFullscreen() || this.open()) &&
            this.template() !== null
    );

    readonly context: FullscreenProgrammeContext = {
        open: this.open,
        close: () => this.hide(),
    };

    private readonly onPointerMove = () => this.pulse();
    private readonly onKeyDown = (event: KeyboardEvent) => {
        if (event.key === 'Escape' && this.open()) {
            event.preventDefault();
            event.stopPropagation();
            this.hide();
        }
    };

    constructor() {
        let seenRequests = this.control.requests();
        effect(() => {
            const requests = this.control.requests();
            if (requests === seenRequests) return;
            seenRequests = requests;
            if (this.enabled() && this.template() !== null) this.open.set(true);
        });
        // The native-view MPV surface paints above DOM: while the guide is
        // open it is hidden (sound keeps playing) so the panel is visible.
        effect((onCleanup) => {
            if (!this.open()) return;
            onCleanup(this.mpvOverlay.acquireExternalModalSurface());
        });
        effect((onCleanup) => {
            const stage = this.stage();
            if (!stage) return;
            this.fullscreen.sync();
            stage.addEventListener('pointermove', this.onPointerMove, {
                passive: true,
            });
            onCleanup(() =>
                stage.removeEventListener('pointermove', this.onPointerMove)
            );
        });
        if (typeof document !== 'undefined') {
            document.addEventListener('keydown', this.onKeyDown, true);
        }
    }

    show(): void {
        this.open.set(true);
    }

    hide(): void {
        this.open.set(false);
    }

    private pulse(): void {
        if (!this.active()) return;
        this.buttonVisible.set(true);
        if (this.idleTimer) clearTimeout(this.idleTimer);
        this.idleTimer = setTimeout(
            () => this.buttonVisible.set(false),
            BUTTON_IDLE_MS
        );
    }

    ngOnDestroy(): void {
        this.fullscreen.dispose();
        if (this.idleTimer) clearTimeout(this.idleTimer);
        if (typeof document !== 'undefined') {
            document.removeEventListener('keydown', this.onKeyDown, true);
        }
    }
}
