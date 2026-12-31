// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.common

import com.yai.player.core.model.ProtocolException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Терпимый разбор JSON. Серверы IPTV присылают числа строками, списки объектами
 * и false вместо пустого значения, поэтому читаем дерево, а не строгие классы.
 */
object JsonX {
    private val json = Json {
        isLenient = true
        ignoreUnknownKeys = true
    }

    fun parse(text: String): JsonElement {
        val clean = text.trimStart('﻿', ' ', '\n', '\r', '\t')
        if (clean.isEmpty()) throw ProtocolException("Empty response instead of JSON")
        return try {
            json.parseToJsonElement(clean)
        } catch (e: SerializationException) {
            throw ProtocolException("Response is not JSON: ${clean.take(120)}", e)
        }
    }
}

/** Поле объекта; null, если это не объект или поля нет. */
fun JsonElement?.at(key: String): JsonElement? = (this as? JsonObject)?.get(key)

fun JsonElement?.obj(): JsonObject? = this as? JsonObject

/** Список элементов: массив как есть, объект-карта — его значения, остальное — пусто. */
fun JsonElement?.list(): List<JsonElement> = when (this) {
    is JsonArray -> this
    is JsonObject -> this.values.toList()
    else -> emptyList()
}

/** Строка без пробелов по краям; null для пустого значения, null, объекта и массива. */
fun JsonElement?.str(): String? {
    val p = this as? JsonPrimitive ?: return null
    if (p is JsonNull) return null
    return p.content.trim().takeIf { it.isNotEmpty() && it != "null" }
}

fun JsonElement?.long(): Long? {
    val s = str() ?: return null
    return s.toLongOrNull() ?: s.toDoubleOrNull()?.takeIf { it.isFinite() }?.toLong()
}

fun JsonElement?.int(): Int? = long()?.takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }?.toInt()

/** true для true, 1, "1", "true", "yes", "on". */
fun JsonElement?.bool(): Boolean = when (str()?.lowercase()) {
    "1", "true", "yes", "on" -> true
    else -> false
}
