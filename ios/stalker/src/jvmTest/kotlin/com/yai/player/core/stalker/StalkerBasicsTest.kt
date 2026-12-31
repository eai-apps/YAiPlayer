// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.stalker

import com.yai.player.core.model.StalkerSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest

class StalkerBasicsTest {
    private fun parse(url: String) = StalkerPortalAddress.parse(url)

    @Test
    fun normalizesShortPortalAddress() {
        val a = parse("http://portal.example:8080/c/")
        assertEquals("http://portal.example:8080/", a.baseUrl)
        assertEquals("http://portal.example:8080/c/", a.referer)
        assertEquals(
            listOf(
                "http://portal.example:8080/portal.php",
                "http://portal.example:8080/server/load.php",
                "http://portal.example:8080/stalker_portal/server/load.php",
            ),
            a.endpoints,
        )
        assertEquals(a, parse("portal.example:8080"))
        assertEquals(a, parse(" http://portal.example:8080/c "))
        assertEquals(a, parse("http://portal.example:8080//c/index.html?x=1"))
    }

    @Test
    fun normalizesStalkerPortalAddress() {
        val expected = listOf(
            "http://host/stalker_portal/server/load.php",
            "http://host/stalker_portal/portal.php",
        )
        for (input in listOf(
            "http://host/stalker_portal/c/",
            "http://host/stalker_portal/c",
            "http://host/stalker_portal/",
            "http://host/stalker_portal/server/load.php",
            "http://host/stalker_portal/server/load.php?type=stb",
        )) {
            val a = parse(input)
            assertEquals(input, "http://host/stalker_portal/", a.baseUrl)
            assertEquals(input, expected, a.endpoints)
            assertEquals(input, "http://host/stalker_portal/c/", a.referer)
        }
    }

    @Test
    fun explicitPortalPhpIsTriedFirst() {
        val a = parse("https://host/portal.php")
        assertEquals("https://host/", a.baseUrl)
        assertEquals(listOf("https://host/portal.php", "https://host/server/load.php"), a.endpoints)
        assertEquals("http://host/server/load.php", parse("http://host/server/load.php").endpoints.first())
    }

    @Test
    fun macIsNormalized() {
        assertEquals("00:1A:79:AB:CD:EF", StalkerDevice.normalizeMac("00:1a:79:ab:cd:ef"))
        assertEquals("00:1A:79:AB:CD:EF", StalkerDevice.normalizeMac(" 00-1A-79-AB-CD-EF "))
        assertEquals("00:1A:79:AB:CD:EF", StalkerDevice.normalizeMac("001a79abcdef"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun shortMacIsRejected() {
        StalkerDevice.normalizeMac("00:1A:79:AB:CD")
    }

    @Test(expected = IllegalArgumentException::class)
    fun garbageMacIsRejected() {
        StalkerDevice.normalizeMac("00:1A:79:AB:CD:EF; drop")
    }

    @Test
    fun deviceValuesAreDerivedFromMac() {
        val mac = "00:1A:79:12:34:56"
        val d = StalkerDevice.from(StalkerSource("s", "S", "http://h/c/", mac = mac.lowercase()))
        fun hex(alg: String, text: String) =
            MessageDigest.getInstance(alg).digest(text.toByteArray()).joinToString("") { "%02X".format(it) }
        assertEquals(mac, d.mac)
        assertEquals(hex("MD5", mac).take(13), d.serialNumber)
        assertEquals(13, d.serialNumber.length)
        assertEquals(hex("SHA-256", mac), d.deviceId)
        assertEquals(hex("SHA-256", d.serialNumber), d.deviceId2)
        assertEquals(hex("SHA-256", d.serialNumber + mac), d.signature)
        assertEquals(64, d.signature.length)
        // значения постоянны для одного MAC
        assertEquals(d, StalkerDevice.from(StalkerSource("other", "O", "http://x/", mac = mac)))
    }

    @Test
    fun explicitDeviceValuesWin() {
        val d = StalkerDevice.from(
            StalkerSource("s", "S", "http://h/c/", mac = "00:1A:79:00:00:01", serialNumber = "SN123", deviceId = "D1", deviceId2 = "D2", signature = "SIG"),
        )
        assertEquals(listOf("SN123", "D1", "D2", "SIG"), listOf(d.serialNumber, d.deviceId, d.deviceId2, d.signature))
    }

    @Test
    fun macIsGeneratedFromLoginWhenMissing() {
        val a = StalkerDevice.from(StalkerSource("s", "S", "http://h/c/", login = "Ivan", password = "1"))
        val b = StalkerDevice.from(StalkerSource("s", "S", "http://h/c/", login = "ivan ", password = "2"))
        val c = StalkerDevice.from(StalkerSource("s", "S", "http://h/c/", login = "petr", password = "1"))
        assertTrue(a.mac.startsWith("00:1A:79:"))
        assertEquals(17, a.mac.length)
        assertEquals(a.mac, b.mac)
        assertNotEquals(a.mac, c.mac)
    }
}
