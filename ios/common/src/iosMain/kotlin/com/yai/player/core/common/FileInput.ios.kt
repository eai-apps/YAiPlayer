// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.common

import com.yai.player.core.model.SourceException
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fread

@OptIn(ExperimentalForeignApi::class)
actual fun openFileInput(path: String): ByteInput {
    val file = fopen(path, "rb") ?: throw SourceException("File is not readable")
    return object : ByteInput {
        private val one = ByteArray(1)
        private var open = true

        override fun read(): Int = if (read(one, 0, 1) <= 0) -1 else one[0].toInt() and 0xFF

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (length <= 0) return 0
            if (!open) return -1
            val count = buffer.usePinned { fread(it.addressOf(offset), 1.convert(), length.convert(), file) }.toInt()
            return if (count <= 0) -1 else count
        }

        override fun close() {
            if (open) { open = false; fclose(file) }
        }
    }
}
