// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.features.epg

/**
 * Логика предложения дополнительных (резервных) источников телепрограммы по очереди.
 *
 * Принцип (решение владельца 13.11):
 * Резервный гид никогда не скачивается сам по себе, чтобы не вешать приставку и сеть.
 * Он ПРЕДЛАГАЕТСЯ пользователю:
 * 1. После загрузки основного гида плейлиста, если у каналов нет телепрограммы,
 *    приложение предлагает: «Загрузить недостающую программу из дополнительного источника 1?».
 * 2. Дополнительные источники опрашиваются строго по очереди (источник 1, затем 2, затем 3).
 * 3. Если после источника N все каналы закрыты (`missing == 0`), следующие не предлагаются.
 * 4. Если пользователь нажал «Не сейчас» ([decline]), предложения прекращаются до следующего обновления.
 * 5. Для Stalker-порталов: если у большинства каналов нет собственной программы (`missing * 2 > total`),
 *    предлагается подключить резервный гид для этого портала.
 */
object GuideOffer {

    /** Описание резервного источника телепрограммы. */
    data class ReserveFeed(
        val id: Long,
        val number: Int,
        val name: String,
        val url: String = "",
        val enabled: Boolean = false,
    )

    /**
     * Карточка предложения дополнительного гида для интерфейса.
     */
    data class Offer(
        /** ID источника телегида. */
        val feedId: Long,
        /** Порядковый номер предложения (1..N). */
        val number: Int,
        /** Сколько каналов пока остаются без телепрограммы. */
        val missing: Int,
        /** Всего активных каналов в плейлисте / портале. */
        val total: Int,
        /** ID портала, если предложение сформировано для конкретного Stalker-портала. */
        val portalId: Long? = null,
        /** Название портала. */
        val portalName: String? = null,
    )

    /**
     * Оценивает необходимость первого предложения после загрузки собственного гида плейлиста.
     */
    fun initialPlaylistOffer(
        missing: Int,
        total: Int,
        feeds: List<ReserveFeed>,
        declined: Boolean = false,
    ): Offer? {
        if (declined || missing <= 0 || feeds.isEmpty() || total <= 0) return null
        val firstFeed = feeds.first()
        return Offer(
            feedId = firstFeed.id,
            number = 1,
            missing = missing,
            total = total,
        )
    }

    /**
     * Оценивает следующее предложение после завершения загрузки источника [currentFeedId].
     */
    fun nextFeedOffer(
        currentFeedId: Long,
        missing: Int,
        total: Int,
        feeds: List<ReserveFeed>,
        declined: Boolean = false,
        portalId: Long? = null,
        portalName: String? = null,
    ): Offer? {
        if (declined || missing <= 0 || total <= 0) return null
        val currentIndex = feeds.indexOfFirst { it.id == currentFeedId }
        if (currentIndex < 0) return null

        val nextFeed = feeds.getOrNull(currentIndex + 1) ?: return null
        return Offer(
            feedId = nextFeed.id,
            number = currentIndex + 2,
            missing = missing,
            total = total,
            portalId = portalId,
            portalName = portalName,
        )
    }

    /**
     * Оценивает предложение резервного гида для Stalker-портала.
     * Предлагается, только если у большинства каналов нет собственной программы (`missing * 2 > total`).
     */
    fun portalOffer(
        portalId: Long,
        portalName: String,
        missing: Int,
        total: Int,
        feeds: List<ReserveFeed>,
        reserveAlreadyEnabled: Boolean = false,
        declined: Boolean = false,
    ): Offer? {
        if (declined || reserveAlreadyEnabled || feeds.isEmpty() || total <= 0) return null
        // Если отсутствует программа у более чем 50% каналов
        if (missing * 2 > total) {
            val firstFeed = feeds.first()
            return Offer(
                feedId = firstFeed.id,
                number = 1,
                missing = missing,
                total = total,
                portalId = portalId,
                portalName = portalName,
            )
        }
        return null
    }
}
