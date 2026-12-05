package com.avoenix.app.update

import org.json.JSONObject

/** What releases/latest.json says about the newest published version. */
class ReleaseInfo(
    val version: String, val versionCode: Int?, val date: String, val file: String, val size: Long,
    val sha256: String, val url: String, val signingCertSha1: String?
)

/**
 * The rules of the update check, with no Android classes so they are unit-tested. The app only ever trusts what these accept:
 * a version like 1.2.3, a 64-character SHA-256, and a download link on this project's own GitHub releases page.
 */
object UpdateRules {
    const val MANIFEST_URL = "https://raw.githubusercontent.com/bonifacenjuguna/Avoenix/main/releases/latest.json"
    const val RELEASE_PREFIX = "https://github.com/bonifacenjuguna/Avoenix/releases/download/"
    const val RELEASES_PAGE = "https://github.com/bonifacenjuguna/Avoenix/releases"
    const val PACKAGE = "com.avoenix.app"
    const val MAX_APK_BYTES = 200L * 1024 * 1024

    private val VERSION = Regex("^\\d{1,4}\\.\\d{1,4}\\.\\d{1,4}$")
    private val HEX64 = Regex("^[0-9a-fA-F]{64}$")

    fun urlAllowed(url: String): Boolean =
        url.startsWith(RELEASE_PREFIX) && url.endsWith(".apk") && !url.contains("..") && !url.contains(' ') && url.length < 300

    /** The manifest as a [ReleaseInfo], or null when anything the app relies on is missing or malformed. */
    fun parse(json: String): ReleaseInfo? = try {
        val o = JSONObject(json)
        val version = o.optString("version")
        val sha = o.optString("sha256")
        val url = o.optString("url")
        val pkg = o.optString("package", PACKAGE)
        if (pkg != PACKAGE || !VERSION.matches(version) || !HEX64.matches(sha) || !urlAllowed(url)) null
        else ReleaseInfo(
            version, if (o.isNull("versionCode")) null else o.optInt("versionCode").takeIf { it > 0 },
            o.optString("date"), o.optString("file"), o.optLong("size", 0L), sha.lowercase(), url,
            o.optString("signingCertSha1").takeIf { it.isNotBlank() && it != "null" }
        )
    } catch (e: Exception) {
        null
    }

    /** True when [remote] is a higher version than [local]. Compares number by number, so 0.0.10 is newer than 0.0.9. */
    fun isNewer(remote: String, local: String): Boolean {
        val a = remote.trim().split('.').map { it.toIntOrNull() ?: 0 }
        val b = local.trim().split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    fun sameHash(a: String, b: String): Boolean = a.trim().equals(b.trim(), ignoreCase = true) && HEX64.matches(a.trim())

    /** "BC:78:6E" and "bc786e" are the same certificate hash. */
    fun normaliseCert(s: String?): String = s.orEmpty().filter { it.isLetterOrDigit() }.uppercase()

    fun sameCert(a: String?, b: String?): Boolean = normaliseCert(a).isNotEmpty() && normaliseCert(a) == normaliseCert(b)
}
