import {
    ChangeDetectionStrategy,
    Component,
    DestroyRef,
    ElementRef,
    inject,
    signal,
    viewChild,
} from '@angular/core';
import { MatIconButton } from '@angular/material/button';
import { MatIcon } from '@angular/material/icon';
import { MatSnackBar } from '@angular/material/snack-bar';
import { Router } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { PORTAL_PLAYER } from '@iptvnator/portal/shared/util';
import { SettingsStore } from '@iptvnator/services';
import {
    PlaybackPositionUpdate,
    ResolvedPortalPlayback,
} from '@iptvnator/shared/interfaces';
import { WebPlayerViewComponent } from '@iptvnator/ui/playback';
import { KitDataService } from './kit-data.service';
import { KitInterfaceService } from './kit-interface.service';
import { toPlayback } from './kit-play';
import { KitItem, KitPlayRequest } from './kit-types';
import { KitTitlebarComponent } from './kit-titlebar.component';

interface Playing {
    id: string;
    playback: ResolvedPortalPlayback;
}

/**
 * The Kit interface: its own page in a frame, the app's player over it.
 * The page asks for sources and says what to play (desktop/kit/desk).
 */
@Component({
    selector: 'app-kit-page',
    templateUrl: './kit-page.component.html',
    styleUrl: './kit-page.component.scss',
    changeDetection: ChangeDetectionStrategy.OnPush,
    imports: [
        KitTitlebarComponent,
        MatIcon,
        MatIconButton,
        TranslatePipe,
        WebPlayerViewComponent,
    ],
})
export class KitPageComponent {
    private readonly frame =
        viewChild.required<ElementRef<HTMLIFrameElement>>('frame');
    private readonly data = inject(KitDataService);
    private readonly kit = inject(KitInterfaceService);
    private readonly router = inject(Router);
    private readonly snackBar = inject(MatSnackBar);
    private readonly player = inject(PORTAL_PLAYER);
    private readonly settings = inject(SettingsStore);

    readonly playing = signal<Playing | null>(null);
    private position = { positionSeconds: 0, durationSeconds: 0 };

    constructor() {
        const onMessage = (event: MessageEvent) => this.receive(event);
        // Before the player's own shortcuts: up and down change the channel.
        const onKey = (event: KeyboardEvent) => this.key(event);
        window.addEventListener('message', onMessage);
        window.addEventListener('keydown', onKey, true);
        inject(DestroyRef).onDestroy(() => {
            window.removeEventListener('message', onMessage);
            window.removeEventListener('keydown', onKey, true);
            void this.data.leave();
        });
    }

    focusFrame(): void {
        this.frame().nativeElement.focus();
    }

    back(ended = false): void {
        const now = this.playing();
        if (!now) return;
        this.playing.set(null);
        this.result(now.id, {
            positionMs: this.position.positionSeconds * 1000,
            durationMs: this.position.durationSeconds * 1000,
            started: true,
            ended,
        });
        setTimeout(() => this.focusFrame());
    }

    zap(direction: 'up' | 'down'): void {
        this.send({
            kind: 'event',
            name: 'yai-shell-channel-change',
            detail: direction,
        });
    }

    onTime(update: PlaybackPositionUpdate): void {
        this.position = {
            positionSeconds: update.currentTime,
            durationSeconds: Number.isFinite(update.duration)
                ? update.duration
                : 0,
        };
    }

    private key(event: KeyboardEvent): void {
        const now = this.playing();
        if (!now || event.ctrlKey || event.metaKey || event.altKey) return;
        const target = event.target as HTMLElement | null;
        if (target?.closest?.('input, textarea, select, [role="menu"]')) return;
        const zap =
            now.playback.isLive &&
            ['ArrowUp', 'ArrowDown', 'PageUp', 'PageDown'].includes(event.key);
        if (zap) {
            event.preventDefault();
            event.stopImmediatePropagation();
            this.zap(event.key.endsWith('Up') ? 'up' : 'down');
            return;
        }
        // Escape first leaves fullscreen and closes what the player has open.
        if (
            (event.key === 'Escape' || event.key === 'Backspace') &&
            !document.fullscreenElement &&
            !document.querySelector('.cdk-overlay-pane:not(:empty)')
        ) {
            event.preventDefault();
            this.back();
        }
    }

    private receive(event: MessageEvent): void {
        if (event.source !== this.frame().nativeElement.contentWindow) return;
        const message = (event.data as { yaiKit?: unknown[] } | null)?.yaiKit;
        if (!Array.isArray(message)) return;
        const [word, first, second, third, fourth] = message;
        switch (word) {
            case 'ask':
                void this.answer(first as number, String(second), third);
                break;
            case 'share':
                void this.data.share(
                    String(first),
                    second === 'recents' ? 'recents' : 'favorites',
                    third as KitItem[],
                    fourth as KitItem[]
                );
                break;
            case 'playNative':
                void this.play(String(first), second as KitPlayRequest);
                break;
            case 'stopNative':
                if (this.playing()?.id === first) this.playing.set(null);
                break;
            case 'toast':
                this.snackBar.open(String(first), undefined, {
                    duration: 4000,
                });
                break;
            case 'toClassic':
                if (first !== 'sources') this.kit.choose('classic');
                void this.router.navigateByUrl(
                    first === 'sources' ? '/workspace/sources' : '/workspace'
                );
                break;
        }
    }

    private async answer(
        id: number,
        name: string,
        value: unknown
    ): Promise<void> {
        let answer: unknown = null;
        try {
            answer =
                name === 'state'
                    ? await this.data.state()
                    : name === 'fileText'
                      ? await this.data.fileText(String(value))
                      : null;
        } catch {
            console.warn('[kit] the app could not answer');
        }
        this.send({ kind: 'answer', id, value: answer });
    }

    private async play(id: string, request: KitPlayRequest): Promise<void> {
        const playback = toPlayback(request);
        if (!this.settings.isEmbeddedPlayer()) {
            // MPV or VLC, chosen in the settings: it opens in its own window.
            try {
                await this.player.openResolvedPlayback(playback, false);
            } finally {
                this.result(id, {});
            }
            return;
        }
        this.position = { positionSeconds: 0, durationSeconds: 0 };
        this.playing.set({ id, playback });
    }

    private result(id: string, result: Record<string, unknown>): void {
        this.send({
            kind: 'event',
            name: 'yaiplayer:android-playback-result',
            detail: { id, result },
        });
    }

    private send(message: Record<string, unknown>): void {
        this.frame().nativeElement.contentWindow?.postMessage(
            { yaiKit: message },
            '*'
        );
    }
}
