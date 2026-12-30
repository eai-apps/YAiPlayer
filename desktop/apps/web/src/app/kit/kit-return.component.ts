import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { MatButton } from '@angular/material/button';
import { MatIcon } from '@angular/material/icon';
import { TranslatePipe } from '@ngx-translate/core';
import { KitInterfaceService } from './kit-interface.service';

/** With Kit chosen, the way back from the classic screens (sources, settings). */
@Component({
    selector: 'app-kit-return',
    changeDetection: ChangeDetectionStrategy.OnPush,
    imports: [MatButton, MatIcon, TranslatePipe],
    template: `
        @if (kit.chosen() === 'kit' && kit.url().startsWith('/workspace')) {
            <button mat-flat-button type="button" (click)="kit.open()">
                <mat-icon>grid_view</mat-icon>
                {{ 'KIT.RETURN' | translate }}
            </button>
        }
    `,
    styles: `
        button {
            position: fixed;
            right: 16px;
            bottom: 16px;
            z-index: 900;
        }
    `,
})
export class KitReturnComponent {
    readonly kit = inject(KitInterfaceService);
}
