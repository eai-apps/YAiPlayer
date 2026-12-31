// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.common

import okio.Buffer
import okio.GzipSource
import okio.Source
import okio.Timeout
import okio.buffer

/** Распаковывает gzip-поток. Okio работает на JVM и на iOS. */
fun gunzip(input: ByteInput): ByteInput {
    val gzip = GzipSource(ByteInputSource(input)).buffer()
    return object : ByteInput {
        private val one = ByteArray(1)
        override fun read(): Int {
            val n = read(one, 0, 1)
            return if (n <= 0) -1 else one[0].toInt() and 0xFF
        }
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (length <= 0) return 0
            val n = gzip.read(buffer, offset, length)
            return if (n < 0) -1 else n
        }
        override fun close() = gzip.close()
    }
}

private class ByteInputSource(private val input: ByteInput) : Source {
    override fun read(sink: Buffer, byteCount: Long): Long {
        val want = minOf(byteCount, 64 * 1024L).toInt().coerceAtLeast(1)
        val tmp = ByteArray(want)
        val n = input.read(tmp, 0, want)
        if (n <= 0) return -1
        sink.write(tmp, 0, n)
        return n.toLong()
    }
    override fun timeout(): Timeout = Timeout.NONE
    override fun close() = input.close()
}
