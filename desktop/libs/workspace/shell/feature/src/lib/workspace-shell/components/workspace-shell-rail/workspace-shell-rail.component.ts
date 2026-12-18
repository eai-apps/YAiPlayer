import {
    ChangeDetectionStrategy,
    Component,
    Injector,
    computed,
    effect,
    inject,
    input,
} from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import { MatMenu, MatMenuItem, MatMenuTrigger } from '@angular/material/menu';
import { MatTooltip } from '@angular/material/tooltip';
import { Router, RouterLink } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import {
    PortalRailLink,
    PortalRailSection,
} from '@iptvnator/portal/shared/util';
import {
    PROFILE_SWITCHER,
    type ServerConnectionState,
    ServerStorageStatusService,
} from '@iptvnator/services';
import {
    PlaylistEpgToolsService,
    SourceRemovalService,
} from '@iptvnator/playlist/shared/ui';
import { StalkerSessionService } from '@iptvnator/portal/stalker/data-access';
import { StalkerStore } from '@iptvnator/portal/stalker/data-access/store';
import type { PlaylistMeta } from '@iptvnator/shared/interfaces';
import { DailySyncService } from './daily-sync.service';
import {
    WorkspaceSyncDialogComponent,
    type WorkspaceSyncDialogData,
} from './workspace-sync-dialog.component';
import { WorkspaceShellRouteStateService } from '../../services/workspace-shell-route-state.service';
import { WorkspaceShellRailLinksComponent } from '../workspace-shell-rail-links/workspace-shell-rail-links.component';

@Component({
    selector: 'app-workspace-shell-rail',
    imports: [
        MatIcon,
        MatMenu,
        MatMenuItem,
        MatMenuTrigger,
        MatTooltip,
        RouterLink,
        TranslatePipe,
        WorkspaceShellRailLinksComponent,
    ],
    templateUrl: './workspace-shell-rail.component.html',
    styleUrl: './workspace-shell-rail.component.scss',
    changeDetection: ChangeDetectionStrategy.OnPush,
})
export class WorkspaceShellRailComponent {
    readonly isMacOS = input(false);
    readonly workspaceLinks = input<PortalRailLink[]>([]);
    readonly primaryContextLinks = input<PortalRailLink[]>([]);
    readonly secondaryContextLinks = input<PortalRailLink[]>([]);
    readonly selectedSection = input<
        PortalRailSection | string | null | undefined
    >(null);
    readonly railProviderClass = input('rail-context-region');
    readonly isSettingsRoute = input(false);

    /** Self-hosted server storage: hidden while `inactive`. */
    readonly serverState = inject(ServerStorageStatusService).state;
    /** The household profile switcher; the app provides it, other hosts have none. */
    readonly switcher = inject(PROFILE_SWITCHER);
    readonly serverIcon = computed(() => SERVER_ICONS[this.serverState()]);
    readonly serverLabelKey = computed(
        () => SERVER_LABEL_KEYS[this.serverState()]
    );

    private readonly epgTools = inject(PlaylistEpgToolsService, {
        optional: true,
    });
    private readonly routeState = inject(WorkspaceShellRouteStateService, {
        optional: true,
    });
    private readonly activePlaylist = computed(
        () => this.routeState?.activePlaylist() ?? null
    );
    /** The refresh menu appears while a source is open. */
    readonly syncAvailable = computed(
        () => !!this.epgTools && !!this.activePlaylist()
    );
    readonly canRefreshPlaylist = computed(
        () => !!this.epgTools?.canRefreshPlaylist(this.activePlaylist())
    );
    readonly canClearEpg = computed(
        () => !!this.epgTools?.canClearEpg(this.activePlaylist())
    );
    readonly canManageEpg = computed(
        () => !!this.epgTools?.canManageEpg(this.activePlaylist())
    );

    /** YAiPlayer Radio (desktop): the site's radio in its own window. */
    readonly radioAvailable = true;

    private readonly router = inject(Router);

    openRadio(): void {
        void this.router.navigate(['/workspace/radio']);
    }

    private readonly dialog = inject(MatDialog);
    private readonly injector = inject(Injector);

    constructor() {
        effect(() => {
            if (!this.activePlaylist()) return;
            try {
                this.injector
                    .get(DailySyncService)
                    .start(() => this.activePlaylist());
            } catch {
                /* the daily check is optional */
            }
        });
    }

    openSync(): void {
        const playlist = this.activePlaylist();
        if (!playlist) return;
        const isStalker = !!playlist.macAddress;
        this.dialog.open<WorkspaceSyncDialogComponent, WorkspaceSyncDialogData>(
            WorkspaceSyncDialogComponent,
            {
                data: {
                    playlist,
                    isStalker,
                    stalkerSync: (what) => this.syncStalker(playlist, what),
                    deletePlaylist: () =>
                        this.injector.get(SourceRemovalService).remove(playlist),
                },
                panelClass: 'yai-glass-dialog',
                backdropClass: 'yai-glass-backdrop',
            }
        );
    }

    /** Stalker: forget the session and read the portal / live list / video library again. */
    private syncStalker(
        playlist: PlaylistMeta,
        what: 'portal' | 'live' | 'library'
    ): void {
        const store = this.injector.get(StalkerStore);
        const session = this.injector.get(StalkerSessionService);
        const previous = store.selectedContentType();
        if (what === 'portal') session.clearCachedToken(playlist._id);
        if (what === 'live') store.setSelectedContentType('itv');
        if (what === 'library') store.setSelectedContentType('vod');
        store.resetCategories();
        store.reloadCategories();
        if (what !== 'portal' && previous !== store.selectedContentType()) {
            store.setSelectedContentType(previous);
        }
    }
}

const SERVER_ICONS: Record<ServerConnectionState, string> = {
    inactive: 'dns',
    online: 'dns',
    offline: 'cloud_off',
    unauthorized: 'lock',
};

const SERVER_LABEL_KEYS: Record<ServerConnectionState, string> = {
    inactive: 'SERVER_STORAGE.STATUS_ONLINE',
    online: 'SERVER_STORAGE.STATUS_ONLINE',
    offline: 'SERVER_STORAGE.STATUS_OFFLINE',
    unauthorized: 'SERVER_STORAGE.STATUS_UNAUTHORIZED',
};
