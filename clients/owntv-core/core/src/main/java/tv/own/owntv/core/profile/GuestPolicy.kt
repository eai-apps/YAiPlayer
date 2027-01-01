package tv.own.owntv.core.profile

import tv.own.owntv.core.database.entity.SourceEntity
import tv.own.owntv.core.model.SourceType
import tv.own.owntv.core.settings.SettingsRepository

/**
 * Guest limits (owner 30.12, п.445; two sources in all since 1.01, п.503):
 * - one source to a guest; a further one gets a guest of its own, up to [MAX_GUESTS] ([GuestSlots]).
 *   Guests made while the limit was four stay with their playlists; only new ones are no longer made.
 * - Regular (registered / non-guest) profiles have no limits.
 * - Hook card on Home is shown once per week to guest users.
 *
 * `isGuest` of the functions that limit adding means "a guest with every guest slot taken"
 * ([SettingsRepository.isGuestFull]).
 */
object GuestPolicy {
    const val MAX_GUESTS = 2

    /** 7 days in milliseconds */
    const val HOOK_DISMISS_DURATION_MS = 7L * 24 * 60 * 60 * 1000L

    fun isPlaylist(type: SourceType): Boolean =
        type == SourceType.M3U || type == SourceType.XTREAM || type == SourceType.LOCAL_BACKUP

    fun isStalker(type: SourceType): Boolean =
        type == SourceType.STALKER

    /**
     * Whether a new source can be added: always, except in a guest that has its source already while
     * no further guest can be made ([isGuest] true).
     */
    fun canAddSource(isGuest: Boolean, currentSources: Collection<SourceEntity>, type: SourceType): Boolean =
        !isGuest || currentSources.isEmpty()

    /** Whether any new source (playlist or stalker) can be added under guest limits. */
    fun canAddAnySource(isGuest: Boolean, currentSources: Collection<SourceEntity>): Boolean =
        !isGuest || currentSources.isEmpty()

    /**
     * Whether the limit for [type] has been reached.
     */
    fun isLimitReached(isGuest: Boolean, currentSources: Collection<SourceEntity>, type: SourceType): Boolean =
        !canAddSource(isGuest, currentSources, type)

    /**
     * Whether the hook card ("Зарегистрируйтесь — плейлисты синхронизируются...") should be shown.
     */
    fun shouldShowHook(isGuest: Boolean, dismissedAt: Long, now: Long = System.currentTimeMillis()): Boolean {
        if (!isGuest) return false
        if (dismissedAt <= 0L) return true
        return (now - dismissedAt) >= HOOK_DISMISS_DURATION_MS
    }
}
