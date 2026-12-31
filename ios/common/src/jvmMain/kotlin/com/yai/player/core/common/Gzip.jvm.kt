// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.common

import java.io.InputStream

/** Адаптер java.io.InputStream → ByteInput, чтобы старые тесты продолжали работать. */
fun InputStream.asByteInput(): ByteInput {
    val source = this
    return object : ByteInput {
        override fun read(): Int = source.read()
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int = source.read(buffer, offset, length)
        override fun close() = source.close()
    }
}
