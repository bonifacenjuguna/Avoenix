package com.avoenix.app.update

import org.junit.Assert.*
import org.junit.Test

class UpdateRulesTest {
    private val sha = "c4ba2413a14df3863c0f2826c2251f4c85fd531fbc2375a82691b5cf2ecb7e1a"
    private fun json(version: String = "0.0.3", url: String = "https://github.com/bonifacenjuguna/Avoenix/releases/download/v0.0.3/Avoenix_v0.0.3.apk", s: String = sha, pkg: String = "com.avoenix.app") =
        """{"package":"$pkg","version":"$version","versionCode":null,"date":"2026-12-05","file":"Avoenix_v0.0.3.apk","size":13485206,"sha256":"$s","url":"$url","signingCertSha1":"BC:78:6E:77"}"""

    @Test fun `a good manifest is read`() {
        val r = UpdateRules.parse(json())!!
        assertEquals("0.0.3", r.version); assertEquals(sha, r.sha256); assertNull(r.versionCode); assertEquals(13485206L, r.size); assertEquals("BC:78:6E:77", r.signingCertSha1)
    }

    @Test fun `the latest json the release tool writes today parses`() {
        val real = """{"app":"Avoenix","package":"com.avoenix.app","version":"0.0.2","versionCode":null,"date":"2026-12-04","minAndroid":"8.0","file":"Avoenix_v0.0.2.apk","size":13485206,"sha256":"$sha","url":"https://github.com/bonifacenjuguna/Avoenix/releases/download/v0.0.2/Avoenix_v0.0.2.apk","signingCertSha1":"BC:78:6E:77:CB:AB:7C:36:0C:37:07:1D:AF:08:D0:33:84:1B:E4:44","signingCertSha256":null,"permissions":null}"""
        assertNotNull(UpdateRules.parse(real))
    }

    @Test fun `a link anywhere else is refused`() {
        listOf("http://github.com/bonifacenjuguna/Avoenix/releases/download/v1/a.apk", "https://evil.example/Avoenix.apk",
            "https://github.com/someoneelse/Avoenix/releases/download/v1/a.apk", "https://github.com/bonifacenjuguna/Avoenix/releases/download/v1/../x.apk",
            "https://github.com/bonifacenjuguna/Avoenix/releases/download/v1/a.zip").forEach { assertNull(it, UpdateRules.parse(json(url = it))) }
    }

    @Test fun `bad version, bad hash and a foreign package are refused`() {
        assertNull(UpdateRules.parse(json(version = "latest"))); assertNull(UpdateRules.parse(json(version = "1.2"))); assertNull(UpdateRules.parse(json(s = "abc")))
        assertNull(UpdateRules.parse(json(pkg = "com.evil.app"))); assertNull(UpdateRules.parse("{")); assertNull(UpdateRules.parse(""))
    }

    @Test fun `versions are compared number by number`() {
        assertTrue(UpdateRules.isNewer("0.0.3", "0.0.2")); assertTrue(UpdateRules.isNewer("0.0.10", "0.0.9")); assertTrue(UpdateRules.isNewer("1.0.0", "0.9.9"))
        assertFalse(UpdateRules.isNewer("0.0.2", "0.0.2")); assertFalse(UpdateRules.isNewer("0.0.1", "0.0.2")); assertFalse(UpdateRules.isNewer("0.1", "0.1.0"))
    }

    @Test fun `hashes compare ignoring case and need to be real hashes`() {
        assertTrue(UpdateRules.sameHash(sha.uppercase(), sha)); assertFalse(UpdateRules.sameHash("", "")); assertFalse(UpdateRules.sameHash(sha, sha.reversed()))
    }

    @Test fun `certificate hashes compare with or without colons`() {
        assertTrue(UpdateRules.sameCert("BC:78:6E", "bc786e")); assertFalse(UpdateRules.sameCert("BC:78:6E", "BC:78:6F")); assertFalse("empty never matches", UpdateRules.sameCert("", ""))
        assertFalse(UpdateRules.sameCert(null, null))
    }
}
