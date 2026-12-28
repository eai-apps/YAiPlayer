import { Injectable, inject } from '@angular/core';
import { Store } from '@ngrx/store';
import { PlaylistActions } from '@iptvnator/m3u-state';
import {
    DatabaseService,
    PlaylistsService,
    DataService,
    RuntimeCapabilitiesService,
    SettingsStore,
    yaiAccountBridge,
} from '@iptvnator/services';
import {
    normalizeStalkerMacAddress,
    normalizeStalkerPortalIdentity,
    type Playlist,
    type PlaylistMeta,
} from '@iptvnator/shared/interfaces';
import {
    STALKER_WATCHDOG_DEFAULT_PERIOD_SECONDS,
    StalkerPortalDiscoveryService,
    stalkerSessionFingerprint,
} from '@iptvnator/portal/stalker/data-access';
import { firstValueFrom } from 'rxjs';

/** Writes a line to account.log in the app data folder (never secrets). */
export function accountLog(line: string): void {
    const bridge = yaiAccountBridge();
    if (typeof bridge === 'function') {
        void bridge({ cmd: 'log', line }).catch(() => undefined);
    }
}

/**
 * Turns an account record into a working local source, the way adding it by
 * hand would: an M3U is downloaded with its channels and a Stalker portal is
 * probed for its real endpoint and session. Nothing here navigates.
 */
@Injectable({ providedIn: 'root' })
export class YaiSourceMaterializer {
    private readonly playlists = inject(PlaylistsService);
    private readonly database = inject(DatabaseService);
    private readonly settings = inject(SettingsStore);
    private readonly discovery = inject(StalkerPortalDiscoveryService);
    private readonly store = inject(Store);
    private readonly runtime = inject(RuntimeCapabilitiesService);
    private readonly data = inject(DataService);
    /** Sources already repaired in this session, so a dead link is not retried in a loop. */
    private readonly repaired = new Set<string>();

    /** Persists a new source. True when it was stored (the account may link it). */
    async create(shell: Playlist, load = true): Promise<boolean> {
        let playlist = shell;
        if (!load) {
            // Navi: stored as is; repair() reads it once its profile is chosen.
        } else if (shell.url && !shell.serverUrl && !shell.portalUrl) {
            playlist = await this.withChannels(shell);
        } else if (shell.portalUrl && shell.macAddress) {
            playlist = { ...shell, ...(await this.probePortal(shell)) };
        }
        try {
            await firstValueFrom(this.playlists.addPlaylist(playlist));
            accountLog(
                `created ${kind(playlist)} source ${playlist._id}: ${playlist.count ?? 0} channels`
            );
            return true;
        } catch (error) {
            accountLog(`create ${playlist._id} failed: ${describe(error)}`);
            return false;
        }
    }

    /** After the account changed a Stalker source's connection: probe it again. */
    async reprobe(id: string): Promise<void> {
        const current = await this.read(id);
        if (!current?.portalUrl || !current.macAddress) return;
        const probed = await this.probePortal(current);
        if (Object.keys(probed).length) await this.save(current, probed);
    }

    /**
     * Sources created by 0.2.0–0.2.2 from the account: M3U without channels
     * and portals that were never probed. Fixed once per session.
     */
    async repair(metas: readonly PlaylistMeta[], linked: ReadonlySet<string>): Promise<boolean> {
        let changed = false;
        for (const meta of metas) {
            if (!linked.has(meta._id) || this.repaired.has(meta._id)) continue;
            const emptyM3u = !!meta.url && !meta.serverUrl && !meta.portalUrl && !meta.count;
            const unprobed =
                !!meta.portalUrl && !!meta.macAddress && meta.isFullStalkerPortal === undefined;
            if (!emptyM3u && !unprobed) continue;
            this.repaired.add(meta._id);
            const current = await this.read(meta._id);
            if (!current) continue;
            if (emptyM3u) {
                const filled = await this.withChannels(current);
                if (filled.count) {
                    await this.save(current, filled);
                    changed = true;
                }
            } else {
                const probed = await this.probePortal(current);
                if (Object.keys(probed).length) {
                    await this.save(current, probed);
                    changed = true;
                }
            }
        }
        return changed;
    }

    private async withChannels(shell: Playlist): Promise<Playlist> {
        try {
            const fetched = this.runtime.isElectron
                ? await window.electron.fetchPlaylistByUrl(
                      shell.url!,
                      shell.title,
                      this.settings.getTrustOptions()
                  )
                : await this.data.fetchPlaylistDefinition(shell.url!);
            return {
                ...fetched,
                _id: shell._id,
                title: shell.title,
                url: shell.url,
                manualEpgUrls: shell.manualEpgUrls ?? fetched.manualEpgUrls,
                importDate: shell.importDate,
                updateDate: Date.now(),
                autoRefresh: shell.autoRefresh,
                favorites: shell.favorites ?? fetched.favorites ?? [],
            };
        } catch (error) {
            accountLog(`download of ${shell._id} failed: ${describe(error)}`);
            return shell;
        }
    }

    private async probePortal(playlist: Playlist): Promise<Partial<Playlist>> {
        const macAddress = normalizeStalkerMacAddress(playlist.macAddress) ?? playlist.macAddress!;
        const identity = normalizeStalkerPortalIdentity({
            serialNumber: playlist.stalkerSerialNumber,
            deviceId1: playlist.stalkerDeviceId1,
            deviceId2: playlist.stalkerDeviceId2,
            signature1: playlist.stalkerSignature1,
            signature2: playlist.stalkerSignature2,
        });
        const credentials = {
            username: playlist.username ?? '',
            password: playlist.password ?? '',
        };
        try {
            const found = await this.discovery.discover(
                playlist.portalUrl!,
                macAddress,
                identity,
                { credentials }
            );
            if (found.status !== 'resolved') {
                accountLog(`portal ${playlist._id}: ${found.status}`);
                return {};
            }
            const out: Partial<Playlist> = {
                macAddress,
                portalUrl: found.portalUrl,
                isFullStalkerPortal: found.isFullStalkerPortal,
            };
            if (found.token) {
                out.stalkerToken = found.token;
                out.stalkerSessionIdentity = stalkerSessionFingerprint({
                    ...playlist,
                    portalUrl: found.portalUrl,
                    macAddress,
                    ...credentials,
                } as Playlist);
                out.stalkerWatchdogTimeout =
                    found.watchdogTimeoutSeconds ?? STALKER_WATCHDOG_DEFAULT_PERIOD_SECONDS;
                out.stalkerTimeslot = found.timeslotSeconds ?? 0;
            }
            if (found.accountInfo) {
                out.stalkerAccountInfo = {
                    login: found.accountInfo.login,
                    expireDate: found.accountInfo.expire_date,
                    tariffPlanName: found.accountInfo.tariff_plan_name,
                    status: found.accountInfo.status,
                };
            }
            accountLog(
                `portal ${playlist._id}: resolved (${found.isFullStalkerPortal ? 'full' : 'panel'})`
            );
            return out;
        } catch (error) {
            accountLog(`portal ${playlist._id} probe failed: ${describe(error)}`);
            return {};
        }
    }

    private async read(id: string): Promise<Playlist | null> {
        return (await firstValueFrom(this.playlists.getPlaylist(id)).catch(
            () => null
        )) as Playlist | null;
    }

    private async save(current: Playlist, patch: Partial<Playlist>): Promise<void> {
        const operationId = this.database.createOperationId('playlist-refresh');
        const saved = await firstValueFrom(
            this.playlists.updatePlaylist(
                current._id,
                { ...current, ...patch, _id: current._id },
                operationId
            )
        );
        this.store.dispatch(
            PlaylistActions.updatePlaylist({
                playlist: saved,
                playlistId: current._id,
                refreshEpg: !!patch.playlist,
                operationId,
                persist: false,
            })
        );
    }
}

function kind(playlist: Playlist): string {
    if (playlist.portalUrl) return 'stalker';
    if (playlist.serverUrl) return 'xtream';
    return 'm3u';
}

function describe(error: unknown): string {
    const text = error instanceof Error ? `${error.name}: ${error.message}` : String(error);
    // Addresses may carry a provider token: never in the log.
    return text.replace(/[a-z][a-z0-9+.-]*:\/\/\S+/gi, '<url>').slice(0, 160);
}
