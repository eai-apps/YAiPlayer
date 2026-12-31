// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.common

import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.UtcOffset
import kotlinx.datetime.offsetAt
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime

/**
 * Часовой пояс без java.time. Идентификатор — IANA («Europe/Moscow») или смещение («+03:00»).
 */
class ZoneId private constructor(val id: String, private val zone: TimeZone) {
    fun offsetSecondsAt(epochMillis: Long): Int =
        zone.offsetAt(Instant.fromEpochMilliseconds(epochMillis)).totalSeconds

    fun localDateTime(epochMillis: Long): CivilDateTime {
        val local = Instant.fromEpochMilliseconds(epochMillis).toLocalDateTime(zone)
        return CivilDateTime(local.year, local.monthNumber, local.dayOfMonth, local.hour, local.minute, local.second)
    }

    fun epochMillis(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int): Long {
        val local = LocalDateTime(year, month, day, hour, minute, second)
        return local.toInstant(zone).toEpochMilliseconds()
    }

    override fun equals(other: Any?): Boolean = other is ZoneId && other.id == id
    override fun hashCode(): Int = id.hashCode()
    override fun toString(): String = id

    companion object {
        val UTC: ZoneId = ZoneId("UTC", TimeZone.UTC)

        fun of(id: String): ZoneId {
            val trimmed = id.trim()
            if (trimmed.isEmpty() || trimmed.equals("UTC", true) || trimmed.equals("GMT", true) || trimmed == "Z") return UTC
            parseOffset(trimmed)?.let { offset ->
                return ZoneId(trimmed, TimeZone.of(offset))
            }
            return try {
                ZoneId(trimmed, TimeZone.of(trimmed))
            } catch (e: Exception) {
                throw IllegalArgumentException("Unknown time zone: $id", e)
            }
        }

        fun ofOffsetSeconds(totalSeconds: Int): ZoneId {
            val offset = UtcOffset(seconds = totalSeconds)
            return ZoneId(offset.toString(), TimeZone.of(offset.toString()))
        }

        private fun parseOffset(text: String): String? {
            val sign = when (text.firstOrNull()) {
                '+' -> 1
                '-' -> -1
                else -> return null
            }
            val digits = text.substring(1).replace(":", "")
            if (digits.length !in 2..4 || !digits.all { it.isDigit() }) return null
            val hours = digits.substring(0, 2).toInt()
            val minutes = if (digits.length == 4) digits.substring(2, 4).toInt() else 0
            if (hours > 18 || minutes > 59) return null
            val total = sign * (hours * 3600 + minutes * 60)
            return UtcOffset(seconds = total).toString()
        }
    }
}

/** Календарные поля без часового пояса. */
data class CivilDateTime(
    val year: Int,
    val month: Int,
    val day: Int,
    val hour: Int,
    val minute: Int,
    val second: Int,
)

fun pad2(value: Int): String = if (value < 10) "0$value" else value.toString()
fun pad4(value: Int): String = value.toString().padStart(4, '0')
