// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.common

import com.yai.player.core.model.ProtocolException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JsonAndTextTest {
    @Test
    fun readsLooselyTypedValues() {
        val js = JsonX.parse("﻿{\"a\":\"12\",\"b\":7,\"c\":null,\"d\":\"\",\"e\":\"1\",\"f\":false,\"g\":3.0}")
        assertEquals(12, js.at("a").int())
        assertEquals("7", js.at("b").str())
        assertNull(js.at("c").str())
        assertNull(js.at("d").str())
        assertTrue(js.at("e").bool())
        assertFalse(js.at("f").bool())
        assertEquals(3L, js.at("g").long())
        assertNull(js.at("missing").int())
    }

    @Test
    fun listAcceptsArrayAndObjectMap() {
        assertEquals(2, JsonX.parse("[1,2]").list().size)
        assertEquals(2, JsonX.parse("{\"1\":{\"x\":1},\"2\":{\"x\":2}}").list().size)
        assertEquals(0, JsonX.parse("false").list().size)
    }

    @Test(expected = ProtocolException::class)
    fun htmlInsteadOfJsonIsProtocolError() {
        JsonX.parse("<html>Authorization failed</html>")
    }

    @Test(expected = ProtocolException::class)
    fun emptyBodyIsProtocolError() {
        JsonX.parse("  ")
    }

    @Test
    fun base64IsDecodedOnlyWhenValid() {
        assertEquals("Новости", TextUtil.decodeBase64OrSelf("0J3QvtCy0L7RgdGC0Lg="))
        assertEquals("Просто текст", TextUtil.decodeBase64OrSelf("Просто текст"))
        assertNull(TextUtil.decodeBase64OrSelf(null))
    }

    @Test
    fun queryIsEncoded() {
        assertEquals("cmd=ffmpeg%20http%3A%2F%2Fa%2Fb&x=1", TextUtil.query(listOf("cmd" to "ffmpeg http://a/b", "x" to "1")))
    }

    @Test
    fun parsesCommonDateFormats() {
        val utc = ZoneId.UTC
        assertEquals(1798761599000L, TextUtil.parseDateMillis("2026-12-31 23:59:59", utc))
        assertEquals(1798761599000L, TextUtil.parseDateMillis("31.12.2026", utc))
        assertEquals(1798761540000L, TextUtil.parseDateMillis("December 31, 2026, 11:59 pm", utc))
        assertEquals(1798761599000L, TextUtil.parseDateMillis("1798761599", utc))
        assertNull(TextUtil.parseDateMillis("0000-00-00 00:00:00", utc))
        assertNull(TextUtil.parseDateMillis("Unlimited", utc))
        assertNull(TextUtil.parseDateMillis("", utc))
    }
}
