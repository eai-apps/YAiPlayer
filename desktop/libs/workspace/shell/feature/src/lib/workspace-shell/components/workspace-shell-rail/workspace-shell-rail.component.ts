import {
    ChangeDetectionStrategy,
    Component,
    computed,
    inject,
    input,
} from '@angular/core';
import { MatIcon } from '@angular/material/icon';
import { MatMenu, MatMenuItem, MatMenuTrigger } from '@angular/material/menu';
import { MatTooltip } from '@angular/material/tooltip';
import { RouterLink } from '@angular/router';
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
import { PlaylistEpgToolsService } from '@iptvnator/playlist/shared/ui';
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
    readonly radioAvailable =
        typeof window !== 'undefined' &&
        typeof window.electron?.yaiRadioOpen === 'function';

    openRadio(): void {
        void window.electron?.yaiRadioOpen?.();
    }

    refreshPlaylist(): void {
        this.epgTools?.refreshPlaylist(this.activePlaylist());
    }

    refreshEpg(): void {
        void this.epgTools?.refreshEpg(this.activePlaylist());
    }

    reloadAll(): void {
        void this.epgTools?.reloadAll(this.activePlaylist());
    }

    clearEpg(): void {
        void this.epgTools?.clearEpg();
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
