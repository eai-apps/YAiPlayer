import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { MatButtonToggleModule } from '@angular/material/button-toggle';
import { TranslatePipe } from '@ngx-translate/core';
import { kitAvailable } from './kit-interface';
import { KitInterfaceService } from './kit-interface.service';

/** The interface choice in Settings → Appearance. Applies at once. */
@Component({
    selector: 'app-kit-setting',
    changeDetection: ChangeDetectionStrategy.OnPush,
    imports: [MatButtonToggleModule, TranslatePipe],
    template: `
        @if (available) {
            <div class="settings-card">
                <div
                    class="setting-item setting-item--full-control"
                    data-setting-id="interface"
                >
                    <div class="setting-item__meta">
                        <h4>{{ 'KIT.INTERFACE' | translate }}</h4>
                        <p>{{ 'KIT.INTERFACE_DESCRIPTION' | translate }}</p>
                    </div>
                    <div class="setting-item__control">
                        <mat-button-toggle-group
                            [value]="kit.chosen()"
                            [attr.aria-label]="'KIT.INTERFACE' | translate"
                            (change)="kit.choose($event.value)"
                        >
                            <mat-button-toggle value="classic">
                                {{ 'KIT.CLASSIC' | translate }}
                            </mat-button-toggle>
                            <mat-button-toggle value="kit">
                                Kit
                            </mat-button-toggle>
                        </mat-button-toggle-group>
                    </div>
                </div>
            </div>
        }
    `,
})
export class KitSettingComponent {
    readonly kit = inject(KitInterfaceService);
    readonly available = kitAvailable();
}
