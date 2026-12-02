package com.avoenix.app.backup

import org.junit.Assert.*
import org.junit.Test

class AvxCryptoTest {
    private val plain = Fixtures.bytes("valid_plain.avx")
    private val pw = "correct horse battery".toCharArray()

    @Test fun `round trip`() {
        val enc = AvxCrypto.encrypt(plain, pw, iterations = 100_000)
        assertTrue(AvxCrypto.isEncrypted(enc))
        assertArrayEquals(plain, AvxCrypto.decrypt(enc, pw))
        assertEquals(3, AvxCodec.read(AvxCrypto.decrypt(enc, pw)).flows.size)
    }

    @Test fun `password and content do not appear in the file`() {
        val enc = String(AvxCrypto.encrypt(plain, pw, iterations = 100_000), Charsets.ISO_8859_1)
        assertFalse(enc.contains("correct horse")); assertFalse(enc.contains("flow-1")); assertFalse(enc.contains("manifest"))
    }

    @Test fun `decrypts the fixture made by the reference implementation`() = assertArrayEquals(plain, AvxCrypto.decrypt(Fixtures.bytes("valid_encrypted.avx"), pw))

    @Test fun `wrong password is refused`() = expectCode(BackupException.Code.WRONG_PASSWORD) { AvxCrypto.decrypt(Fixtures.bytes("valid_encrypted.avx"), "nope nope nope".toCharArray()) }
    @Test fun `empty password asks for one`() = expectCode(BackupException.Code.NEEDS_PASSWORD) { AvxCrypto.decrypt(Fixtures.bytes("valid_encrypted.avx"), CharArray(0)) }

    @Test fun `flipped ciphertext bit is detected`() {
        val enc = AvxCrypto.encrypt(plain, pw, iterations = 100_000); enc[enc.size - 5] = (enc[enc.size - 5].toInt() xor 1).toByte()
        expectCode(BackupException.Code.WRONG_PASSWORD) { AvxCrypto.decrypt(enc, pw) }
    }

    @Test fun `altered header is detected`() {
        val enc = AvxCrypto.encrypt(plain, pw, iterations = 100_000); enc[30] = (enc[30].toInt() xor 1).toByte()
        expectCode(BackupException.Code.WRONG_PASSWORD) { AvxCrypto.decrypt(enc, pw) }
    }

    @Test fun `absurd iteration count is refused without doing the work`() {
        val enc = AvxCrypto.encrypt(plain, pw, iterations = 100_000)
        java.nio.ByteBuffer.wrap(enc).putInt(6, 2_000_000_000)
        expectCode(BackupException.Code.CORRUPTED) { AvxCrypto.decrypt(enc, pw) }
    }

    @Test fun `a newer envelope version is refused`() {
        val enc = AvxCrypto.encrypt(plain, pw, iterations = 100_000); enc[4] = 9
        expectCode(BackupException.Code.UNSUPPORTED_VERSION) { AvxCrypto.decrypt(enc, pw) }
    }

    @Test fun `two encryptions of the same data differ`() =
        assertFalse(AvxCrypto.encrypt(plain, pw, 100_000).contentEquals(AvxCrypto.encrypt(plain, pw, 100_000)))
}
