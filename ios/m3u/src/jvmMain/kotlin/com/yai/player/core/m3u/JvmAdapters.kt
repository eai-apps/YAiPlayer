// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.m3u

import com.yai.player.core.common.ZoneId
import com.yai.player.core.common.asByteInput
import com.yai.player.core.model.Catchup
import java.io.InputStream
import java.nio.charset.Charset

/** Совместимость со старыми вызовами на JVM: поток и java.nio.charset.Charset. */
fun M3uParser.parse(
    input: InputStream,
    fallbackCharset: Charset = Charset.forName("windows-1251"),
    onHeader: (M3uHeader) -> Unit = {},
    onEntry: (M3uEntry) -> Unit,
): M3uStats = parse(input.asByteInput(), fallbackCharset.name(), onHeader, onEntry)

fun M3uPlaylist.Companion.read(
    input: InputStream,
    fallbackCharset: Charset = Charset.forName("windows-1251"),
): M3uPlaylist = read(input.asByteInput(), fallbackCharset.name())

fun CatchupUrlBuilder.build(
    liveUrl: String,
    catchup: Catchup,
    startEpochSeconds: Long,
    durationSeconds: Long,
    nowEpochSeconds: Long,
    zone: java.time.ZoneId,
): String? = build(liveUrl, catchup, startEpochSeconds, durationSeconds, nowEpochSeconds, ZoneId.of(zone.id))
