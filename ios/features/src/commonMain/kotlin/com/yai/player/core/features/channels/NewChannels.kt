// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.features.channels

import com.yai.player.core.model.Channel
import kotlinx.datetime.Clock

/**
 * Определение и учет новых каналов, добавленных провайдером.
 *
 * Логика (на основе наработок YAiPlayer):
 * 1. Каналы хранятся в категории «Новые каналы» в течение недели (7 дней).
 * 2. Первый проход по источнику только запоминает существующие каналы и не объявляет их новыми.
 * 3. Защита от подмены плейлиста: если новых каналов больше половины от всего списка
 *    (`newKeys.size > currentKeys.size / 2`), считается, что под тем же адресом появился другой
 *    плейлист, и массовое добавление не объявляется новыми каналами.
 * 4. Устаревшие записи (> 7 дней) или удаленные провайдером каналы автоматически исключаются.
 */
object NewChannels {

    /** Время хранения канала в категории «Новые каналы» — 7 дней. */
    const val KEEP_MILLIS: Long = 7L * 24 * 3_600_000L

    /**
     * Результат сравнения списков каналов.
     */
    data class DiffResult(
        /** Число новых каналов для показа в уведомлении («Провайдер добавил N новых каналов»). */
        val freshAddedCount: Int,
        /** Ключи каналов, впервые обнаруженных в этом проходе. */
        val newlyAddedKeys: List<String>,
        /** Актуальная карта добавленных каналов (ключ -> время добавления в миллисекундах). */
        val updatedAddedMap: Map<String, Long>,
        /** Полный набор известных ключей каналов для сохранения на будущее. */
        val updatedKnownKeys: Set<String>,
    )

    /**
     * Сравнивает текущие ключи каналов с ранее известными.
     *
     * @param knownKeys ранее известные ключи каналов источника (null при первой синхронизации).
     * @param currentKeys текущие ключи каналов от провайдера.
     * @param existingAddedMap сохраненная карта ранее добавленных новых каналов (ключ -> timestamp).
     * @param now текущее время в миллисекундах.
     */
    fun computeDiff(
        knownKeys: Set<String>?,
        currentKeys: Collection<String>,
        existingAddedMap: Map<String, Long> = emptyMap(),
        now: Long = Clock.System.now().toEpochMilliseconds(),
    ): DiffResult {
        val currentSet = currentKeys.toSet()
        if (currentSet.isEmpty()) {
            return DiffResult(
                freshAddedCount = 0,
                newlyAddedKeys = emptyList(),
                updatedAddedMap = existingAddedMap.filterKeys { it in currentSet },
                updatedKnownKeys = emptySet(),
            )
        }

        // Очищаем устаревшие записи (старше 7 дней) и те, которых больше нет в плейлисте
        val resultAdded = cleanExpired(existingAddedMap, currentSet, now).toMutableMap()
        val newlyAdded = mutableListOf<String>()
        var freshCount = 0

        if (knownKeys != null && knownKeys.isNotEmpty()) {
            val potentialNewKeys = currentSet.filter { it !in knownKeys }
            // Если больше половины списка новые — это другой плейлист, а не обновление каналов
            if (potentialNewKeys.size <= currentSet.size / 2) {
                for (key in potentialNewKeys) {
                    if (key !in resultAdded) {
                        resultAdded[key] = now
                        newlyAdded.add(key)
                        freshCount++
                    }
                }
            }
        }

        return DiffResult(
            freshAddedCount = freshCount,
            newlyAddedKeys = newlyAdded,
            updatedAddedMap = resultAdded,
            updatedKnownKeys = currentSet,
        )
    }

    /**
     * Фильтрует карту добавленных каналов, оставляя только не истекшие (< 7 дней)
     * и присутствующие в [validKeys].
     */
    fun cleanExpired(
        addedMap: Map<String, Long>,
        validKeys: Set<String>,
        now: Long = Clock.System.now().toEpochMilliseconds(),
    ): Map<String, Long> {
        return addedMap.filter { (k, addedAt) ->
            k in validKeys && (now - addedAt) in 0 until KEEP_MILLIS
        }
    }

    /**
     * Возвращает список каналов для категории «Новые каналы» в порядке добавления (свежие вверху).
     */
    fun filterNewChannels(
        channels: List<Channel>,
        addedMap: Map<String, Long>,
    ): List<Channel> {
        if (addedMap.isEmpty() || channels.isEmpty()) return emptyList()
        val channelMap = channels.associateBy { it.id }
        return addedMap.entries
            .sortedByDescending { it.value } // сначала самые свежие
            .mapNotNull { channelMap[it.key] }
    }
}
