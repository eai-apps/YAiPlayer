// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.xmltv

import com.yai.player.core.common.ZoneId
import com.yai.player.core.common.asByteInput
import java.io.InputStream

fun XmltvParser.parse(
    input: InputStream,
    shiftMillis: Long = 0,
    defaultZone: ZoneId = ZoneId.UTC,
    onChannel: (XmltvChannel) -> Unit = {},
    onProgramme: (XmltvProgramme) -> Unit,
): XmltvStats = parse(input.asByteInput(), shiftMillis, defaultZone, onChannel, onProgramme)

fun XmltvParser.parse(
    input: InputStream,
    shiftMillis: Long = 0,
    defaultZone: java.time.ZoneId,
    onChannel: (XmltvChannel) -> Unit = {},
    onProgramme: (XmltvProgramme) -> Unit,
): XmltvStats = parse(input.asByteInput(), shiftMillis, ZoneId.of(defaultZone.id), onChannel, onProgramme)

fun XmltvParser.parseTime(text: String?, defaultZone: java.time.ZoneId): Long? =
    parseTime(text, ZoneId.of(defaultZone.id))

fun XmltvEpgStore.load(
    input: InputStream,
    fromMillis: Long? = null,
    toMillis: Long? = null,
    channelIds: Set<String>? = null,
): XmltvStats = load(input.asByteInput(), fromMillis, toMillis, channelIds)
