package ru.agimate.mobile.core.platform

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class IosCryptoTest {

    @Test
    fun `sha256 matches known vector and base64url has no padding or plus slash`() {
        val crypto = IosCrypto()
        val hex = crypto.sha256("abc".encodeToByteArray())
            .joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", hex)
        val bytes = byteArrayOf(0xFB.toByte(), 0xFF.toByte(), 0xFE.toByte(), 0x00)
        val encoded = crypto.base64UrlNoPad(bytes)
        assertFalse(encoded.contains('='))
        assertFalse(encoded.contains('+'))
        assertFalse(encoded.contains('/'))
        assertEquals("-__-AA", encoded)
    }

    @Test
    fun `sha256 of empty input matches known vector`() {
        val crypto = IosCrypto()
        val hex = crypto.sha256(ByteArray(0))
            .joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", hex)
    }

    @Test
    fun `random bytes have requested length and differ`() {
        val crypto = IosCrypto()
        val a = crypto.randomBytes(32)
        val b = crypto.randomBytes(32)
        assertEquals(32, a.size)
        assertFalse(a.contentEquals(b))
        assertFailsWith<IllegalArgumentException> { crypto.randomBytes(-1) }
    }
}
