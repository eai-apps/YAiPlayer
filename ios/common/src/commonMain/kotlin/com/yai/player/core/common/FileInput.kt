// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.common

/** Файл на устройстве потоком: большой плейлист и телепрограмма не загружаются в память целиком. */
expect fun openFileInput(path: String): ByteInput

/** То же, но сжатый gzip файл сразу распаковывается. */
fun openPlainFile(path: String): ByteInput {
    val stream = BufferedByteInput(openFileInput(path))
    stream.mark(2)
    val first = stream.read()
    val second = stream.read()
    stream.reset()
    return if (first == 0x1F && second == 0x8B) gunzip(stream) else stream
}
