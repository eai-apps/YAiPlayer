// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.core.repository

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import tv.own.owntv.core.database.entity.SourceEntity
import tv.own.owntv.core.settings.SettingsRepository
import tv.own.owntv.core.stalker.StalkerAuthManager
import tv.own.owntv.core.sync.work.CatalogSyncScheduler
import kotlinx.coroutines.flow.first

/**
 * Owner 9.12 (п.181): «Удалить плейлист» straight from the refresh menu, not only from Settings → Sources.
 * The same steps as the Sources screen: stop its sync, drop the portal session, delete the source with
 * everything remembered for it, and forget it as the default. A signed-in account picks the deletion up by
 * itself (AccountService sends local source removals to the account).
 */
class SourceDeleter(
    private val sources: SourceRepository,
    private val scheduler: CatalogSyncScheduler,
    private val stalkerAuth: StalkerAuthManager,
    private val settings: SettingsRepository,
) {
    suspend fun delete(source: SourceEntity) {
        scheduler.cancelSync(source.id)
        stalkerAuth.invalidate(source.id)
        withContext(NonCancellable) {
            tv.own.owntv.core.account.UserRemovals.remove(source.id) {
                sources.deleteSource(source)
                if (settings.defaultSourceId.first() == source.id) settings.clearDefaultSource()
            }
        }
    }
}
