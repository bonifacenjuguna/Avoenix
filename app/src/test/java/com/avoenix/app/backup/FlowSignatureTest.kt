package com.avoenix.app.backup

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class FlowSignatureTest {
    private val kp = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    private val pub = kp.public.encoded
    private val signer = AvxCodec.Signer { m -> FlowSignature.create(kp.private, pub, m, "Ann") }
    private val content = BackupContent(BackupKind.FLOWS, listOf(Fixtures.flow("solo")), emptyMap())

    @Test fun `a signed file reads back with a valid signature`() {
        val parsed = AvxCodec.read(AvxCodec.build(content, "0.0.3", 1, signer))
        val s = parsed.signature!!
        assertTrue(s.valid); assertEquals("Ann", s.signerName); assertEquals(FlowSignature.fingerprint(pub), s.fingerprint)
        assertEquals("solo", parsed.flows.single().id)
    }

    @Test fun `an unsigned file has no signature`() = assertNull(AvxCodec.read(AvxCodec.build(content, "0.0.3", 1)).signature)

    @Test fun `changing a flow after signing is caught by the checksum`() {
        val good = AvxCodec.build(content, "0.0.3", 1, signer)
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            ZipInputStream(good.inputStream()).use { zin ->
                var e = zin.nextEntry
                while (e != null) {
                    var data = zin.readBytes()
                    if (e.name.startsWith("workflows/")) data = String(data).replace("Flow solo", "Flow evil").toByteArray()
                    z.putNextEntry(ZipEntry(e.name)); z.write(data); z.closeEntry(); e = zin.nextEntry
                }
            }
        }
        expectCode(BackupException.Code.CORRUPTED) { AvxCodec.read(out.toByteArray()) }
    }

    @Test fun `a signature moved onto a different manifest is reported as not matching`() {
        val a = AvxCodec.build(content, "0.0.3", 1, signer)
        val b = AvxCodec.build(BackupContent(BackupKind.FLOWS, listOf(Fixtures.flow("other")), emptyMap()), "0.0.3", 2)
        val sig = entry(a, FlowSignature.ENTRY)
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            ZipInputStream(b.inputStream()).use { zin -> var e = zin.nextEntry; while (e != null) { z.putNextEntry(ZipEntry(e.name)); z.write(zin.readBytes()); z.closeEntry(); e = zin.nextEntry } }
            z.putNextEntry(ZipEntry(FlowSignature.ENTRY)); z.write(sig); z.closeEntry()
        }
        assertFalse(AvxCodec.read(out.toByteArray()).signature!!.valid)
    }

    @Test fun `garbage or a foreign algorithm is not a signature`() {
        assertNull(FlowSignature.verify("nope".toByteArray(), ByteArray(1)))
        assertNull(FlowSignature.verify("""{"alg":"RSA","pub":"AA","sig":"AA"}""".toByteArray(), ByteArray(1)))
    }

    @Test fun `fingerprints are stable and differ per key`() {
        val other = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair().public.encoded
        assertEquals(FlowSignature.fingerprint(pub), FlowSignature.fingerprint(pub)); assertNotEquals(FlowSignature.fingerprint(pub), FlowSignature.fingerprint(other))
        assertEquals(10 * 3 - 1, FlowSignature.fingerprint(pub).length)
    }

    @Test fun `signer name is trimmed and capped`() {
        val long = AvxCodec.Signer { m -> FlowSignature.create(kp.private, pub, m, "  " + "n".repeat(200) + "  ") }
        assertEquals(60, AvxCodec.read(AvxCodec.build(content, "0.0.3", 1, long)).signature!!.signerName.length)
    }

    private fun entry(zip: ByteArray, name: String): ByteArray {
        ZipInputStream(zip.inputStream()).use { zin -> var e = zin.nextEntry; while (e != null) { if (e.name == name) return zin.readBytes(); e = zin.nextEntry } }
        error("no $name")
    }
}
