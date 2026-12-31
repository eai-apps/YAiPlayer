// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.xmltv

internal actual class SyncLock {
    private val monitor = Any()
    actual fun <T> withLock(block: () -> T): T = synchronized(monitor, block)
}
