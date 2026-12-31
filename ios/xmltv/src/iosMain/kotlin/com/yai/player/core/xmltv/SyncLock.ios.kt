// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.xmltv

import platform.Foundation.NSLock

internal actual class SyncLock {
    private val lock = NSLock()

    actual fun <T> withLock(block: () -> T): T {
        lock.lock()
        try {
            return block()
        } finally {
            lock.unlock()
        }
    }
}
