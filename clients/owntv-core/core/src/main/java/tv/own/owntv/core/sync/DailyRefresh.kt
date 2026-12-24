// Copyright (C) 2026 YAiPlayer authors. Original code, written for YAiPlayer.
package tv.own.owntv.core.sync

import androidx.annotation.StringRes
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import tv.own.owntv.core.R
import tv.own.owntv.core.settings.SettingsRepository

/** «Ежедневное обновление» as one choice (owner 25.12, п.286–287): what refreshes by itself every day, or nothing. */
enum class DailyRefresh(@StringRes val label: Int) {
    ALL(R.string.daily_mode_all),
    CHANNELS(R.string.daily_mode_channels),
    GUIDE(R.string.daily_mode_guide),
    OFFER(R.string.daily_mode_offer),
    OFF(R.string.daily_mode_off),
    ;

    companion object {
        fun of(background: Boolean, offer: Boolean, channels: Boolean, guide: Boolean): DailyRefresh = when {
            !background -> OFF
            offer -> OFFER
            channels && guide -> ALL
            guide -> GUIDE
            else -> CHANNELS
        }

        fun observe(settings: SettingsRepository): Flow<DailyRefresh> = combine(
            settings.backgroundResyncEnabled, settings.dailyRefreshOffer, settings.dailyRefreshChannels, settings.dailyRefreshGuide, ::of,
        )

        suspend fun set(settings: SettingsRepository, mode: DailyRefresh) {
            settings.setDailyRefreshOffer(mode == OFFER)
            if (mode == ALL || mode == CHANNELS || mode == GUIDE) {
                settings.setDailyRefreshChannels(mode != GUIDE)
                settings.setDailyRefreshGuide(mode != CHANNELS)
            }
            settings.setBackgroundResyncEnabled(mode != OFF) // schedules or cancels the background job itself
        }

        /** The hours offered; night and early morning first, when nobody watches. */
        val HOURS = listOf(3, 4, 5, 6, 7, 8, 9, 12, 15, 18, 21, 23)
    }
}
