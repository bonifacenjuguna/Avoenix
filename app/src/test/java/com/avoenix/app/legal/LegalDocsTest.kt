package com.avoenix.app.legal

import java.io.File
import org.junit.Assert.*
import org.junit.Test

/**
 * Guards the /legal folder, which is both the app's offline documents and the website.
 * Fails the build if a document is broken, so a bad edit never ships.
 */
class LegalDocsTest {
    private val legal = listOf(File("../legal"), File("legal")).first { it.exists() }
    // Placeholders come from config.json, plus legal/release.json (latest version, file name and SHA-256, written by
    // tools/release/release.mjs when an APK is published; website only, so it is not bundled into the app).
    private fun jsonStrings(name: String): Map<String, String> = File(legal, name).takeIf { it.exists() }?.let { f ->
        Regex("\"(\\w+)\"\\s*:\\s*\"([^\"]*)\"").findAll(f.readText()).associate { it.groupValues[1] to it.groupValues[2] }
    }.orEmpty()
    private val vars: Map<String, String> = jsonStrings("release.json") + jsonStrings("config.json")

    private fun files(dir: String) = File(legal, dir).listFiles { f -> f.extension == "md" }?.sortedBy { it.name }.orEmpty()
    private val app = files("app"); private val web = files("web")

    @Test fun `there are documents`() { assertTrue(app.size >= 10); assertTrue(web.isNotEmpty()) }

    @Test fun `every document has complete front matter`() {
        for (f in app + web) assertNotNull("${f.name}: missing or incomplete front matter", parseDocText(f.readText(), f.nameWithoutExtension, true, vars))
    }

    @Test fun `slugs are unique across app and web`() {
        val names = (app + web).map { it.nameWithoutExtension }
        assertEquals("duplicate slug", names.size, names.toSet().size)
    }

    @Test fun `every placeholder is defined in config json`() {
        for (f in app + web) assertEquals("${f.name}: unknown placeholder", emptyList<String>(), unknownPlaceholders(f.readText(), vars))
    }

    @Test fun `every internal link points to a real document`() {
        val slugs = (app + web).map { it.nameWithoutExtension }.toSet()
        for (f in app + web) for (l in internalLinks(f.readText())) assertTrue("${f.name} links to /$l which does not exist", l in slugs)
    }

    @Test fun `markdown parser reads headings lists and tables`() {
        val b = parseMarkdown("# T\n\nHello **x**\n\n- a\n- b\n\n| A | B |\n|---|---|\n| 1 | 2 |\n")
        assertTrue(b[0] is MdBlock.H); assertTrue(b[1] is MdBlock.P)
        assertEquals(listOf("a", "b"), (b[2] as MdBlock.L).items)
        assertEquals(listOf(listOf("1", "2")), (b[3] as MdBlock.T).rows)
    }

    @Test fun `front matter and placeholders`() {
        val d = parseDocText("---\ntitle: A\nsummary: B\ngroup: G\norder: 2\nversion: 1.0\nupdated: 2026-01-01\n---\nHi {{owner}}", "a", true, mapOf("owner" to "Me"))
        assertEquals("Hi Me", d?.body); assertEquals(2, d?.order)
        assertNull(parseDocText("no front matter", "a", true, emptyMap()))
    }
}
