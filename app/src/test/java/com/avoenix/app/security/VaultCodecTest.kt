package com.avoenix.app.security

import org.junit.Assert.*
import org.junit.Test

class VaultCodecTest {
    private val key = VaultCodec.newKey()

    @Test fun `round trip`() {
        val text = """[{"id":"a","name":"Pay rent","steps":[]}]"""
        val enc = VaultCodec.encrypt(key, text, "workflows")
        assertTrue(VaultCodec.isEncrypted(enc)); assertFalse("must not contain the text", enc.contains("Pay rent"))
        assertEquals(text, VaultCodec.decrypt(key, enc, "workflows"))
    }

    @Test fun `same text encrypts differently each time`() =
        assertNotEquals(VaultCodec.encrypt(key, "x", "k"), VaultCodec.encrypt(key, "x", "k"))

    @Test fun `a value copied to another setting does not open`() =
        assertNull(VaultCodec.decrypt(key, VaultCodec.encrypt(key, "secret", "workflows"), "schedules"))

    @Test fun `wrong key does not open`() =
        assertNull(VaultCodec.decrypt(VaultCodec.newKey(), VaultCodec.encrypt(key, "secret", "k"), "k"))

    @Test fun `a changed byte is detected`() {
        val enc = VaultCodec.encrypt(key, "secret value", "k")
        val i = enc.length - 3
        val bad = enc.substring(0, i) + (if (enc[i] == 'A') 'B' else 'A') + enc.substring(i + 1)
        assertNull(VaultCodec.decrypt(key, bad, "k"))
    }

    @Test fun `old plain values are returned as they are`() = assertEquals("[]", VaultCodec.decrypt(key, "[]", "workflows"))

    @Test fun `garbage never throws`() {
        assertNull(VaultCodec.decrypt(key, "enc1:", "k")); assertNull(VaultCodec.decrypt(key, "enc1:%%%not base64", "k"))
        assertNull(VaultCodec.decrypt(key, "enc1:AAAA", "k"))
    }

    @Test fun `empty and non-latin text survive`() {
        assertEquals("", VaultCodec.decrypt(key, VaultCodec.encrypt(key, "", "k"), "k"))
        assertEquals("Lipa kwa M-Pesa 日本語 🔒", VaultCodec.decrypt(key, VaultCodec.encrypt(key, "Lipa kwa M-Pesa 日本語 🔒", "k"), "k"))
    }

    @Test fun `key must be 32 bytes`() { try { VaultCodec.encrypt(ByteArray(16), "x", "k"); fail() } catch (e: IllegalArgumentException) {} }
}
