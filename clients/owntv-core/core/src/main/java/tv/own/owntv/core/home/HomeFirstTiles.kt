package tv.own.owntv.core.home

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import tv.own.owntv.core.database.dao.CategoryDao
import tv.own.owntv.core.database.dao.SourceDao
import tv.own.owntv.core.model.MediaType
import tv.own.owntv.core.repository.activeProfileSources
import tv.own.owntv.core.settings.SettingsRepository

/**
 * Home is read once when it opens. A portal entered for the first time gets its categories some seconds later, and Home
 * stayed empty («Пока нечего показывать») until the person left it (seen on the walk-through, 31.12). While [missing] is
 * true, Home is read again a few times once the categories have come; a Home with its tiles costs one small query.
 */
suspend fun reloadHomeUntilTiles(
    settings: SettingsRepository,
    sourceDao: SourceDao,
    categoryDao: CategoryDao,
    missing: () -> Boolean,
    reload: () -> Unit,
) {
    activeProfileSources(settings, sourceDao).map { it.sourceIds }.distinctUntilChanged().collectLatest { ids ->
        if (ids.isEmpty()) return@collectLatest
        categoryDao.observe(ids, MediaType.LIVE).map { it.isNotEmpty() }.distinctUntilChanged().collectLatest { some ->
            if (some) repeat(TRIES) {
                delay(PAUSE_MS)
                if (!missing()) return@collectLatest
                reload()
            }
        }
    }
}

private const val TRIES = 5
private const val PAUSE_MS = 2_500L
