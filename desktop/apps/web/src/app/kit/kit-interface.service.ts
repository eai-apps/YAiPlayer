import { inject, Injectable, signal } from '@angular/core';
import { NavigationEnd, Router } from '@angular/router';
import { filter, take } from 'rxjs';
import {
    kitAvailable,
    readInterface,
    writeInterface,
    YaiInterface,
} from './kit-interface';

@Injectable({ providedIn: 'root' })
export class KitInterfaceService {
    private readonly router = inject(Router);
    readonly chosen = signal<YaiInterface>(readInterface());
    readonly url = signal('');

    constructor() {
        this.router.events
            ?.pipe(filter((event) => event instanceof NavigationEnd))
            .subscribe((event) => this.url.set(event.urlAfterRedirects));
    }

    /** Once per start, after sign-in and the profile picker: on to Kit. */
    openChosenAtStart(): void {
        if (!kitAvailable() || this.chosen() !== 'kit') return;
        this.router.events
            ?.pipe(
                filter(
                    (event) =>
                        event instanceof NavigationEnd &&
                        event.urlAfterRedirects.startsWith('/workspace')
                ),
                take(1)
            )
            .subscribe(() => void this.open());
    }

    open(): Promise<boolean> {
        return this.router.navigateByUrl('/kit');
    }

    choose(value: YaiInterface): void {
        writeInterface(value);
        this.chosen.set(value);
        if (value === 'kit') void this.open();
    }
}
