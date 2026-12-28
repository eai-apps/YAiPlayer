import {
    ChangeDetectionStrategy,
    Component,
    computed,
    inject,
} from '@angular/core';
import { DomSanitizer } from '@angular/platform-browser';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { TranslatePipe } from '@ngx-translate/core';
import { ShellRadioComponent } from './shell-radio.component';

const RADIO_URL = 'https://yaiplay-radio.pages.dev/';

/**
 * YAiPlayer Radio inside the app window: the radio site (tiles, equalizer,
 * covers, categories, favorites synced with the account) next to the other
 * workspace sections. The "open in a window" action is the fallback.
 */
@Component({
    selector: 'app-radio-page',
    imports: [MatButtonModule, MatIconModule, ShellRadioComponent, TranslatePipe],
    changeDetection: ChangeDetectionStrategy.OnPush,
    styles: `
        :host {
            display: flex;
            flex-direction: column;
            width: 100%;
            height: 100%;
            min-height: 0;
            position: relative;
        }
        iframe {
            flex: 1 1 auto;
            width: 100%;
            border: 0;
            background: #040e0b;
        }
        .radio-page__window {
            position: absolute;
            right: 12px;
            bottom: 12px;
            opacity: 0.7;
        }
    `,
    template: `
        @if (inShell) {
        <!-- A remote cannot enter another site's frame: the shell draws the radio itself. -->
        <app-shell-radio />
        } @else {
        <iframe
            title="YAiPlayer Radio"
            allow="autoplay; encrypted-media; fullscreen"
            [src]="src()"
            data-test-id="radio-frame"
        ></iframe>
        <button
            type="button"
            mat-icon-button
            class="radio-page__window"
            [attr.aria-label]="'WORKSPACE.SHELL.RADIO' | translate"
            (click)="openWindow()"
        >
            <mat-icon>open_in_new</mat-icon>
        </button>
        }
    `,
})
export class RadioPageComponent {
    protected readonly inShell = 'TvShell' in window;
    private readonly sanitizer = inject(DomSanitizer);
    readonly src = computed(() =>
        this.sanitizer.bypassSecurityTrustResourceUrl(RADIO_URL)
    );

    openWindow(): void {
        void window.electron?.yaiRadioOpen?.();
    }
}
