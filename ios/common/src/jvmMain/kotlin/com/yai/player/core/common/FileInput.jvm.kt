// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.common

import java.io.FileInputStream

actual fun openFileInput(path: String): ByteInput {
    val stream = FileInputStream(path)
    return object : ByteInput {
        override fun read(): Int = stream.read()
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int = stream.read(buffer, offset, length)
        override fun close() = stream.close()
    }
}
