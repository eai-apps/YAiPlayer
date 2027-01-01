// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.stalker

import kotlin.concurrent.Volatile

/**
 * Шаги работы с порталом для журнала: что спросили и чем кончилось.
 * Ни токенов, ни MAC, ни адреса сервера: только путь API, код ответа и размер.
 */
object PortalTrace {
    @Volatile
    private var lines: List<String> = emptyList()

    fun add(line: String) {
        lines = (lines + line.take(200)).takeLast(40)
    }

    fun clear() {
        lines = emptyList()
    }

    fun text(): String = lines.joinToString("\n")
}
