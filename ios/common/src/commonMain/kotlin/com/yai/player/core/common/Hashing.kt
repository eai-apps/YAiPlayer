// Copyright (C) 2026 YAi. All rights reserved.
package com.yai.player.core.common

/** MD5, SHA-1 и SHA-256 без java.security: один и тот же код на JVM и на iOS. */
object Hashing {
    fun md5(data: ByteArray): ByteArray = Md5.digest(data)
    fun sha1(data: ByteArray): ByteArray = Sha1.digest(data)
    fun sha256(data: ByteArray): ByteArray = Sha256.digest(data)

    fun md5HexUpper(text: String): String = hexUpper(md5(text.encodeToByteArray()))
    fun sha1HexLower(text: String): String = hexLower(sha1(text.encodeToByteArray()))
    fun sha256HexUpper(text: String): String = hexUpper(sha256(text.encodeToByteArray()))

    fun hexUpper(bytes: ByteArray): String = hex(bytes, upper = true)
    fun hexLower(bytes: ByteArray): String = hex(bytes, upper = false)

    private fun hex(bytes: ByteArray, upper: Boolean): String {
        val digits = if (upper) "0123456789ABCDEF" else "0123456789abcdef"
        val out = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            out[i * 2] = digits[v ushr 4]
            out[i * 2 + 1] = digits[v and 0x0F]
        }
        return out.concatToString()
    }
}

private object Md5 {
    private val shifts = intArrayOf(
        7, 12, 17, 22, 7, 12, 17, 22, 7, 12, 17, 22, 7, 12, 17, 22,
        5, 9, 14, 20, 5, 9, 14, 20, 5, 9, 14, 20, 5, 9, 14, 20,
        4, 11, 16, 23, 4, 11, 16, 23, 4, 11, 16, 23, 4, 11, 16, 23,
        6, 10, 15, 21, 6, 10, 15, 21, 6, 10, 15, 21, 6, 10, 15, 21,
    )
    private val k = IntArray(64) { i ->
        ((1L shl 32) * kotlin.math.abs(kotlin.math.sin((i + 1).toDouble()))).toLong().toInt()
    }

    fun digest(message: ByteArray): ByteArray {
        val padded = pad(message, littleEndianLength = true)
        var a0 = 0x67452301
        var b0 = 0xefcdab89.toInt()
        var c0 = 0x98badcfe.toInt()
        var d0 = 0x10325476
        val m = IntArray(16)
        var offset = 0
        while (offset < padded.size) {
            for (i in 0 until 16) {
                val j = offset + i * 4
                m[i] = (padded[j].toInt() and 0xFF) or
                    ((padded[j + 1].toInt() and 0xFF) shl 8) or
                    ((padded[j + 2].toInt() and 0xFF) shl 16) or
                    ((padded[j + 3].toInt() and 0xFF) shl 24)
            }
            var a = a0
            var b = b0
            var c = c0
            var d = d0
            for (i in 0 until 64) {
                val f: Int
                val g: Int
                when {
                    i < 16 -> {
                        f = (b and c) or (b.inv() and d)
                        g = i
                    }
                    i < 32 -> {
                        f = (d and b) or (d.inv() and c)
                        g = (5 * i + 1) % 16
                    }
                    i < 48 -> {
                        f = b xor c xor d
                        g = (3 * i + 5) % 16
                    }
                    else -> {
                        f = c xor (b or d.inv())
                        g = (7 * i) % 16
                    }
                }
                val sum = a + f + k[i] + m[g]
                a = d
                d = c
                c = b
                b += IntegerRotate.left(sum, shifts[i])
            }
            a0 += a
            b0 += b
            c0 += c
            d0 += d
            offset += 64
        }
        return intsToBytesLe(intArrayOf(a0, b0, c0, d0))
    }
}

private object Sha1 {
    fun digest(message: ByteArray): ByteArray {
        val padded = pad(message, littleEndianLength = false)
        var h0 = 0x67452301
        var h1 = 0xEFCDAB89.toInt()
        var h2 = 0x98BADCFE.toInt()
        var h3 = 0x10325476
        var h4 = 0xC3D2E1F0.toInt()
        val w = IntArray(80)
        var offset = 0
        while (offset < padded.size) {
            for (i in 0 until 16) w[i] = readIntBe(padded, offset + i * 4)
            for (i in 16 until 80) w[i] = IntegerRotate.left(w[i - 3] xor w[i - 8] xor w[i - 14] xor w[i - 16], 1)
            var a = h0
            var b = h1
            var c = h2
            var d = h3
            var e = h4
            for (i in 0 until 80) {
                val f: Int
                val k: Int
                when {
                    i < 20 -> {
                        f = (b and c) or (b.inv() and d)
                        k = 0x5A827999
                    }
                    i < 40 -> {
                        f = b xor c xor d
                        k = 0x6ED9EBA1
                    }
                    i < 60 -> {
                        f = (b and c) or (b and d) or (c and d)
                        k = 0x8F1BBCDC.toInt()
                    }
                    else -> {
                        f = b xor c xor d
                        k = 0xCA62C1D6.toInt()
                    }
                }
                val temp = IntegerRotate.left(a, 5) + f + e + k + w[i]
                e = d
                d = c
                c = IntegerRotate.left(b, 30)
                b = a
                a = temp
            }
            h0 += a
            h1 += b
            h2 += c
            h3 += d
            h4 += e
            offset += 64
        }
        return intsToBytesBe(intArrayOf(h0, h1, h2, h3, h4))
    }
}

private object Sha256 {
    private val k = intArrayOf(
        0x428a2f98, 0x71374491, 0xb5c0fbcf.toInt(), 0xe9b5dba5.toInt(), 0x3956c25b, 0x59f111f1, 0x923f82a4.toInt(), 0xab1c5ed5.toInt(),
        0xd807aa98.toInt(), 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe.toInt(), 0x9bdc06a7.toInt(), 0xc19bf174.toInt(),
        0xe49b69c1.toInt(), 0xefbe4786.toInt(), 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
        0x983e5152.toInt(), 0xa831c66d.toInt(), 0xb00327c8.toInt(), 0xbf597fc7.toInt(), 0xc6e00bf3.toInt(), 0xd5a79147.toInt(), 0x06ca6351, 0x14292967,
        0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e.toInt(), 0x92722c85.toInt(),
        0xa2bfe8a1.toInt(), 0xa81a664b.toInt(), 0xc24b8b70.toInt(), 0xc76c51a3.toInt(), 0xd192e819.toInt(), 0xd6990624.toInt(), 0xf40e3585.toInt(), 0x106aa070,
        0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
        0x748f82ee, 0x78a5636f, 0x84c87814.toInt(), 0x8cc70208.toInt(), 0x90befffa.toInt(), 0xa4506ceb.toInt(), 0xbef9a3f7.toInt(), 0xc67178f2.toInt(),
    )

    fun digest(message: ByteArray): ByteArray {
        val padded = pad(message, littleEndianLength = false)
        var h0 = 0x6a09e667
        var h1 = 0xbb67ae85.toInt()
        var h2 = 0x3c6ef372
        var h3 = 0xa54ff53a.toInt()
        var h4 = 0x510e527f
        var h5 = 0x9b05688c.toInt()
        var h6 = 0x1f83d9ab
        var h7 = 0x5be0cd19
        val w = IntArray(64)
        var offset = 0
        while (offset < padded.size) {
            for (i in 0 until 16) w[i] = readIntBe(padded, offset + i * 4)
            for (i in 16 until 64) {
                val s0 = IntegerRotate.right(w[i - 15], 7) xor IntegerRotate.right(w[i - 15], 18) xor (w[i - 15] ushr 3)
                val s1 = IntegerRotate.right(w[i - 2], 17) xor IntegerRotate.right(w[i - 2], 19) xor (w[i - 2] ushr 10)
                w[i] = w[i - 16] + s0 + w[i - 7] + s1
            }
            var a = h0
            var b = h1
            var c = h2
            var d = h3
            var e = h4
            var f = h5
            var g = h6
            var h = h7
            for (i in 0 until 64) {
                val s1 = IntegerRotate.right(e, 6) xor IntegerRotate.right(e, 11) xor IntegerRotate.right(e, 25)
                val ch = (e and f) xor (e.inv() and g)
                val temp1 = h + s1 + ch + k[i] + w[i]
                val s0 = IntegerRotate.right(a, 2) xor IntegerRotate.right(a, 13) xor IntegerRotate.right(a, 22)
                val maj = (a and b) xor (a and c) xor (b and c)
                val temp2 = s0 + maj
                h = g
                g = f
                f = e
                e = d + temp1
                d = c
                c = b
                b = a
                a = temp1 + temp2
            }
            h0 += a
            h1 += b
            h2 += c
            h3 += d
            h4 += e
            h5 += f
            h6 += g
            h7 += h
            offset += 64
        }
        return intsToBytesBe(intArrayOf(h0, h1, h2, h3, h4, h5, h6, h7))
    }
}

private object IntegerRotate {
    fun left(value: Int, bits: Int): Int = (value shl bits) or (value ushr (32 - bits))
    fun right(value: Int, bits: Int): Int = (value ushr bits) or (value shl (32 - bits))
}

private fun pad(message: ByteArray, littleEndianLength: Boolean): ByteArray {
    val bitLength = message.size.toLong() * 8
    val padLength = ((56 - (message.size + 1) % 64) + 64) % 64
    val out = ByteArray(message.size + 1 + padLength + 8)
    message.copyInto(out)
    out[message.size] = 0x80.toByte()
    val lenOffset = out.size - 8
    if (littleEndianLength) {
        for (i in 0 until 8) out[lenOffset + i] = ((bitLength ushr (8 * i)) and 0xFF).toByte()
    } else {
        for (i in 0 until 8) out[lenOffset + i] = ((bitLength ushr (8 * (7 - i))) and 0xFF).toByte()
    }
    return out
}

private fun readIntBe(data: ByteArray, offset: Int): Int =
    ((data[offset].toInt() and 0xFF) shl 24) or
        ((data[offset + 1].toInt() and 0xFF) shl 16) or
        ((data[offset + 2].toInt() and 0xFF) shl 8) or
        (data[offset + 3].toInt() and 0xFF)

private fun intsToBytesBe(values: IntArray): ByteArray {
    val out = ByteArray(values.size * 4)
    for (i in values.indices) {
        val v = values[i]
        out[i * 4] = (v ushr 24).toByte()
        out[i * 4 + 1] = (v ushr 16).toByte()
        out[i * 4 + 2] = (v ushr 8).toByte()
        out[i * 4 + 3] = v.toByte()
    }
    return out
}

private fun intsToBytesLe(values: IntArray): ByteArray {
    val out = ByteArray(values.size * 4)
    for (i in values.indices) {
        val v = values[i]
        out[i * 4] = v.toByte()
        out[i * 4 + 1] = (v ushr 8).toByte()
        out[i * 4 + 2] = (v ushr 16).toByte()
        out[i * 4 + 3] = (v ushr 24).toByte()
    }
    return out
}
