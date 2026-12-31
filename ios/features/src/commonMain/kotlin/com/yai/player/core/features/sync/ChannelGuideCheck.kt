// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.features.sync

import com.yai.player.core.model.Channel

/**
 * Проверка наличия телепрограммы у каналов.
 *
 * Используется:
 * 1. В контекстном меню канала («Проверить телепрограмму») для диагностики, под каким id ищется EPG
 *    и сколько передач найдено.
 * 2. При пакетном анализе списка каналов для выявления каналов без программы и расчета покрытия.
 */
object ChannelGuideCheck {

    /**
     * Результат проверки телепрограммы для отдельного канала.
     */
    sealed class ChannelEpgStatus {
        /** Программа найдена: указан [epgKey] и количество предстоящих передач [upcomingCount]. */
        data class HasGuide(val epgKey: String, val upcomingCount: Int) : ChannelEpgStatus()

        /** У канала есть идентификатор EPG [epgKey], но в базе нет передач на ближайшее время. */
        data class NoProgrammes(val epgKey: String) : ChannelEpgStatus()

        /** У канала вообще не указан EPG id (ни tvg-id в плейлисте, ни ручная привязка). */
        data object NoEpgId : ChannelEpgStatus()
    }

    /**
     * Сводный отчет о покрытии телепрограммой списка каналов.
     */
    data class CoverageReport(
        val totalChannels: Int,
        val coveredCount: Int,
        val missingCount: Int,
        val coveredPercent: Double,
        val missingChannels: List<Channel>,
    )

    /**
     * Определяет нормализованный EPG-ключ канала с приоритетом ручной привязки (если задана).
     */
    fun effectiveEpgKey(channel: Channel, manualMappingKey: String? = null): String? {
        val raw = manualMappingKey ?: channel.tvgId
        return raw?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
    }

    /**
     * Оценивает статус программы канала по количеству найденных предстоящих передач [upcomingCount].
     */
    fun evaluateStatus(
        channel: Channel,
        upcomingCount: Int,
        manualMappingKey: String? = null,
    ): ChannelEpgStatus {
        val key = effectiveEpgKey(channel, manualMappingKey) ?: return ChannelEpgStatus.NoEpgId
        return if (upcomingCount > 0) {
            ChannelEpgStatus.HasGuide(key, upcomingCount)
        } else {
            ChannelEpgStatus.NoProgrammes(key)
        }
    }

    /**
     * Проверяет покрытие списка каналов набором ключей [keysWithProgrammes], для которых есть телепрограмма.
     *
     * @param channels проверяемые каналы.
     * @param keysWithProgrammes нормализованные (lowercase) ключи EPG, у которых есть актуальные передачи.
     * @param manualMappings словарь ручных сопоставлений (channelId -> epgKey).
     */
    fun checkCoverage(
        channels: List<Channel>,
        keysWithProgrammes: Set<String>,
        manualMappings: Map<String, String> = emptyMap(),
    ): CoverageReport {
        if (channels.isEmpty()) {
            return CoverageReport(
                totalChannels = 0,
                coveredCount = 0,
                missingCount = 0,
                coveredPercent = 0.0,
                missingChannels = emptyList(),
            )
        }

        val missing = ArrayList<Channel>()
        var covered = 0

        for (ch in channels) {
            val key = effectiveEpgKey(ch, manualMappings[ch.id])
            if (key != null && key in keysWithProgrammes) {
                covered++
            } else {
                missing.add(ch)
            }
        }

        val total = channels.size
        val percent = (covered.toDouble() / total.toDouble()) * 100.0

        return CoverageReport(
            totalChannels = total,
            coveredCount = covered,
            missingCount = missing.size,
            coveredPercent = percent,
            missingChannels = missing,
        )
    }
}
