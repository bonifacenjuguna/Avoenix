package com.avoenix.app.backup

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class AvxCodecTest {
    private fun content(vararg ids: String) = BackupContent(BackupKind.FULL, ids.map { Fixtures.flow(it) }, mapOf("ov_handle" to 48, "ov_snap" to true, "apps" to setOf("com.a.b")))

    @Test fun `full backup round trips`() {
        val parsed = AvxCodec.read(AvxCodec.build(content("a", "b", "c"), "0.0.1", 1_700_000_000_000))
        assertEquals(3, parsed.flows.size); assertEquals(3, parsed.manifest.workflowCount)
        assertEquals(48, parsed.settings["ov_handle"]); assertEquals(setOf("com.a.b"), parsed.settings["apps"])
        assertEquals(1, parsed.manifest.formatVersion); assertEquals("0.0.1", parsed.manifest.appVersion)
        assertEquals(1_700_000_000_000, parsed.manifest.createdAt)
        assertTrue(BackupCategory.FLOWS in parsed.manifest.categories && BackupCategory.OVERLAY in parsed.manifest.categories)
    }

    @Test fun `single flow export`() {
        val parsed = AvxCodec.read(AvxCodec.build(BackupContent(BackupKind.FLOWS, listOf(Fixtures.flow("solo")), emptyMap()), "0.0.1", 1))
        assertEquals("solo", parsed.flows.single().id); assertTrue(parsed.settings.isEmpty()); assertEquals(BackupKind.FLOWS, parsed.manifest.kind)
    }

    @Test fun `reads the fixture made by the reference implementation`() {
        val parsed = AvxCodec.read(Fixtures.bytes("valid_plain.avx"))
        assertEquals(3, parsed.flows.size); assertEquals("DARK", parsed.settings["theme"])
        assertEquals(setOf("OBSERVE"), parsed.settings["appcap_com.android.calculator2"])
    }

    @Test fun `tampered file is corrupted`() = expectCode(BackupException.Code.CORRUPTED) { AvxCodec.read(Fixtures.bytes("tampered_checksum.avx")) }
    @Test fun `path traversal is unsafe`() = expectCode(BackupException.Code.UNSAFE) { AvxCodec.read(Fixtures.bytes("traversal.avx")) }
    @Test fun `future version is unsupported`() = expectCode(BackupException.Code.UNSUPPORTED_VERSION) { AvxCodec.read(Fixtures.bytes("future_version.avx")) }
    @Test fun `text file is not a backup`() = expectCode(BackupException.Code.NOT_A_BACKUP) { AvxCodec.read(Fixtures.bytes("not_a_backup.avx")) }
    @Test fun `truncated archive is rejected`() = expectCode(BackupException.Code.CORRUPTED) { AvxCodec.read(Fixtures.bytes("truncated.avx")) }
    @Test fun `duplicate flow ids are invalid`() = expectCode(BackupException.Code.INVALID) { AvxCodec.read(Fixtures.bytes("duplicate_ids.avx")) }

    @Test fun `encrypted file asks for a password`() = expectCode(BackupException.Code.NEEDS_PASSWORD) { AvxCodec.read(Fixtures.bytes("valid_encrypted.avx")) }

    @Test fun `unlisted file is rejected`() {
        val good = AvxCodec.build(content("a"), "0.0.1", 1)
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            java.util.zip.ZipInputStream(good.inputStream()).use { zin ->
                var e = zin.nextEntry
                while (e != null) { z.putNextEntry(ZipEntry(e.name)); z.write(zin.readBytes()); z.closeEntry(); e = zin.nextEntry }
            }
            z.putNextEntry(ZipEntry("workflows/999.json")); z.write("{}".toByteArray()); z.closeEntry()
        }
        expectCode(BackupException.Code.CORRUPTED) { AvxCodec.read(out.toByteArray()) }
    }

    @Test fun `zip bomb is stopped by the size limit`() {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z -> z.putNextEntry(ZipEntry("manifest.json")); z.write(ByteArray(9 * 1024 * 1024)); z.closeEntry() }
        assertTrue("bomb must be small when compressed", out.size() < 200_000)
        expectCode(BackupException.Code.TOO_LARGE) { AvxCodec.read(out.toByteArray()) }
    }

    @Test fun `more than the allowed number of flows is refused`() {
        val flows = (1..AvxCodec.MAX_FLOWS + 1).map { Fixtures.flow("f$it") }
        expectCode(BackupException.Code.UNSAFE) { AvxCodec.read(AvxCodec.build(BackupContent(BackupKind.FLOWS, flows, emptyMap()), "0.0.1", 1)) }
    }

    @Test fun `large backup of 1000 flows reads`() {
        val rnd = java.util.Random(1)
        val flows = (1..1000).map { Fixtures.flow("f$it", desc = (1..7500).map { "0123456789abcdef"[rnd.nextInt(16)] }.joinToString("")) }
        val bytes = AvxCodec.build(BackupContent(BackupKind.FLOWS, flows, emptyMap()), "0.0.1", 1)
        assertEquals(1000, AvxCodec.read(bytes).flows.size)
    }

    @Test fun `unknown and out of range settings are dropped with a warning`() {
        val p = SettingsSchema.fromJson("""{"version":1,"values":{"ov_handle":{"t":"i","v":9999},"ov_snap":{"t":"b","v":true},"made_up_key":{"t":"i","v":1},"theme":{"t":"s","v":"PINK"}}}""")
        assertEquals(mapOf<String, Any>("ov_snap" to true), p.values)
        assertEquals(3, p.warnings.size)
    }

    @Test fun `the notifications capability survives a backup round trip`() {
        val content = BackupContent(BackupKind.FULL, emptyList(), mapOf("apps" to setOf("com.a.b"), "appcap_com.a.b" to setOf("OBSERVE", "NOTIFICATIONS")))
        assertEquals(setOf("OBSERVE", "NOTIFICATIONS"), AvxCodec.read(AvxCodec.build(content, "0.0.1", 1)).settings["appcap_com.a.b"])
        assertNull(SettingsSchema.normalise("appcap_com.a.b", setOf("MADE_UP")))
    }

    @Test fun `engine switches and secrets are not settings that can be restored`() {
        listOf("engine_OVERLAY", "onboarding_done", "recent_search", "workflows", "disc_OVERLAY").forEach { assertFalse(it, SettingsSchema.isKnown(it)) }
    }
}
