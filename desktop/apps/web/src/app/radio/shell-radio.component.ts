import {
    ChangeDetectionStrategy,
    Component,
    computed,
    inject,
    signal,
} from '@angular/core';
import { MatIconModule } from '@angular/material/icon';
import { TranslatePipe } from '@ngx-translate/core';
import {
    RadioCollection,
    RadioStation,
    ShellRadioService,
} from './shell-radio.service';

/** [key of the word, tag of Radio Browser] */
const GENRES: readonly (readonly [string, string])[] = [
    ['POP', 'pop'],
    ['ROCK', 'rock'],
    ['DANCE', 'dance'],
    ['HOUSE', 'house'],
    ['TECHNO', 'techno'],
    ['TRANCE', 'trance'],
    ['ELECTRONIC', 'electronic'],
    ['HIPHOP', 'hiphop'],
    ['CHANSON', 'chanson'],
    ['RETRO', 'oldies'],
    ['Y80', '80s'],
    ['Y90', '90s'],
    ['Y2000', '2000s'],
    ['JAZZ', 'jazz'],
    ['BLUES', 'blues'],
    ['CLASSICAL', 'classical'],
    ['LOUNGE', 'lounge'],
    ['LOFI', 'lofi'],
    ['METAL', 'metal'],
    ['LATINO', 'latino'],
    ['DISCO', 'disco'],
    ['FOLK', 'folk'],
    ['KIDS', 'children'],
    ['NEWS', 'news'],
];
const COUNTRIES = ['UA', 'RU', 'DE', 'PL', 'BY', 'KZ', 'US', 'GB', 'FR', 'IT', 'ES', 'TR'];

/** YAiPlay Radio inside the shell: real buttons a remote can walk through, and a list a finger can scroll. */
@Component({
    selector: 'app-shell-radio',
    imports: [MatIconModule, TranslatePipe],
    changeDetection: ChangeDetectionStrategy.OnPush,
    templateUrl: './shell-radio.component.html',
    styleUrl: './shell-radio.component.scss',
})
export class ShellRadioComponent {
    readonly radio = inject(ShellRadioService);
    readonly genres = GENRES;
    readonly section = signal(this.radio.favorites().length ? 'favorites' : 'top');
    readonly collections = signal<RadioCollection[]>([]);
    readonly found = signal<RadioStation[]>([]);
    readonly busy = signal(false);
    readonly broken = signal(false);
    readonly dead = signal<ReadonlySet<string>>(new Set());
    readonly stations = computed(() =>
        this.section() === 'favorites' ? this.radio.favorites() : this.found()
    );
    readonly countries = COUNTRIES.map((code) => ({ code, name: this.countryName(code) }));
    private request = 0;

    constructor() {
        if (this.section() !== 'favorites') void this.open('top');
        this.radio.collections().then(
            (list) => this.collections.set(list),
            () => undefined
        );
    }

    async open(section: string, query = ''): Promise<void> {
        this.section.set(section);
        this.broken.set(false);
        const request = ++this.request;
        if (section === 'favorites') return;
        const collection = this.collections().find(({ id }) => `set:${id}` === section);
        if (collection) {
            this.found.set(collection.stations);
            return;
        }
        this.busy.set(true);
        this.found.set([]);
        try {
            const [kind, value] = section.split(':');
            const list = await this.radio.search(
                kind === 'tag'
                    ? { tag: value }
                    : kind === 'land'
                      ? { countrycode: value }
                      : { name: query }
            );
            if (request === this.request) this.found.set(list);
        } catch {
            if (request === this.request) this.broken.set(true);
        } finally {
            if (request === this.request) this.busy.set(false);
        }
    }

    search(field: HTMLInputElement): void {
        const words = field.value.trim();
        if (!words) return;
        field.blur();
        void this.open('search', words);
    }

    retry(): void {
        void this.open(this.section() === 'search' ? 'top' : this.section());
    }

    pictureFailed(station: RadioStation): void {
        this.dead.set(new Set(this.dead()).add(station.id));
    }

    private countryName(code: string): string {
        try {
            const language = document.documentElement.lang || navigator.language;
            const names = Intl as unknown as {
                DisplayNames: new (
                    locales: string[],
                    options: { type: 'region' }
                ) => { of(code: string): string | undefined };
            };
            return new names.DisplayNames([language], { type: 'region' }).of(code) ?? code;
        } catch {
            return code;
        }
    }
}
