// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.stalker

import com.yai.player.core.common.Hashing
import com.yai.player.core.model.StalkerSource

/**
 * Данные «приставки», которыми клиент представляется порталу.
 *
 * Настоящая приставка MAG хранит серийный номер и идентификаторы в железе. Клиенты без приставки
 * выводят их из MAC по общепринятым правилам; портал эти значения не проверяет, а запоминает
 * при первом входе и потом сравнивает. Поэтому для одного MAC они обязаны быть постоянными.
 * Любое значение можно задать явно в [StalkerSource].
 */
data class StalkerDevice(
    val mac: String,
    val serialNumber: String,
    val deviceId: String,
    val deviceId2: String,
    val signature: String,
) {
    companion object {
        const val MAC_PREFIX = "00:1A:79"
        const val MODEL = "MAG250"
        val MODELS = listOf("MAG200", "MAG250", "MAG254", "MAG256", "MAG270", "MAG275", "MAG322", "MAG349", "MAG351", "MAG420", "MAG424", "MAG520", "MAG524", "AuraHD")
        const val USER_AGENT =
            "Mozilla/5.0 (QtEmbedded; U; Linux; C) AppleWebKit/533.3 (KHTML, like Gecko) MAG200 stbapp ver: 2 rev: 250 Safari/533.3"
        fun xUserAgent(model: String) = "Model: $model; Link: WiFi"

        fun from(source: StalkerSource): StalkerDevice {
            val mac = source.mac?.takeIf { it.isNotBlank() }?.let { normalizeMac(it) }
                ?: generateMac(source.login ?: source.portalUrl)
            val serial = source.serialNumber?.takeIf { it.isNotBlank() } ?: serialFor(mac)
            return StalkerDevice(
                mac = mac,
                serialNumber = serial,
                deviceId = source.deviceId?.takeIf { it.isNotBlank() } ?: sha256Upper(mac),
                deviceId2 = source.deviceId2?.takeIf { it.isNotBlank() } ?: sha256Upper(serial),
                signature = source.signature?.takeIf { it.isNotBlank() } ?: sha256Upper(serial + mac),
            )
        }

        /** Приводит MAC к виду 00:1A:79:AB:CD:EF. Принимает разделители «:», «-», «.» и запись без них. */
        fun normalizeMac(input: String): String {
            val hex = input.trim().uppercase().filter { it in '0'..'9' || it in 'A'..'F' }
            val separatorsOnly = input.trim().all { it.isLetterOrDigit() || it == ':' || it == '-' || it == '.' }
            require(hex.length == 12 && separatorsOnly) { "Invalid MAC address: $input" }
            return hex.chunked(2).joinToString(":")
        }

        /** Постоянный MAC вида 00:1A:79:XX:XX:XX, выведенный из строки (например, из логина). */
        fun generateMac(seed: String): String {
            val digest = Hashing.sha256(seed.trim().lowercase().encodeToByteArray())
            return MAC_PREFIX + ":" + digest.take(3).joinToString(":") { byte ->
                val v = byte.toInt() and 0xFF
                "0123456789ABCDEF".substring(v shr 4, (v shr 4) + 1) + "0123456789ABCDEF".substring(v and 0x0F, (v and 0x0F) + 1)
            }
        }

        /** Серийный номер: первые 13 знаков MD5 от MAC, заглавными. */
        fun serialFor(mac: String): String = hexUpper("MD5", mac).take(13)

        fun sha256Upper(text: String): String = hexUpper("SHA-256", text)

        private fun hexUpper(algorithm: String, text: String): String = when (algorithm) {
            "MD5" -> Hashing.md5HexUpper(text)
            else -> Hashing.sha256HexUpper(text)
        }
    }
}
