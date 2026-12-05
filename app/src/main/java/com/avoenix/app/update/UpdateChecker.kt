package com.avoenix.app.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * The update check. It runs only when the person taps "Check for updates": there is no background polling and nothing is sent
 * except an ordinary request for two public files on this project's GitHub page. Avoenix never installs anything by itself.
 *
 * Before an update is offered for installation it has to pass four checks, all on the phone:
 *  1. the download link is on this project's own GitHub releases page;
 *  2. the file's SHA-256 equals the one published in releases/latest.json (the same value the release pipeline recorded);
 *  3. the file is the Avoenix package, at the version the manifest says;
 *  4. it is signed with the same certificate as the app that is installed now (and, when the manifest names a certificate, that one).
 * Then the system installer takes over and asks the person to confirm, as it does for any install.
 */
object UpdateChecker {
    class Failure(message: String) : Exception(message)

    private fun open(url: String): HttpURLConnection {
        require(url.startsWith("https://")) { "Only secure links are used." }
        return (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000; readTimeout = 30_000; instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Avoenix-update-check")
        }
    }

    /** The newest published release, as the manifest describes it. */
    suspend fun fetchLatest(): ReleaseInfo = withContext(Dispatchers.IO) {
        val c = open(UpdateRules.MANIFEST_URL)
        try {
            if (c.responseCode != 200) throw Failure("The update information could not be reached (HTTP ${c.responseCode}).")
            val text = c.inputStream.use { ins ->
                val buf = java.io.ByteArrayOutputStream(); val chunk = ByteArray(4096)
                while (buf.size() <= 64 * 1024) { val n = ins.read(chunk); if (n < 0) break; buf.write(chunk, 0, n) }
                if (buf.size() > 64 * 1024) throw Failure("The update information was larger than expected, so it was ignored.")
                buf.toString("UTF-8")
            }
            UpdateRules.parse(text) ?: throw Failure("The update information was not in the expected form, so it was ignored.")
        } catch (e: Failure) { throw e }
        catch (e: Exception) { throw Failure("No connection, or the update information could not be read.") }
        finally { c.disconnect() }
    }

    /** Downloads the package into the app's cache and runs checks 2 to 4. Returns the file only if all of them pass. */
    suspend fun downloadAndVerify(ctx: Context, info: ReleaseInfo, onProgress: (Int) -> Unit): File = withContext(Dispatchers.IO) {
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val out = File(dir, "avoenix-${info.version}.apk")
        val tmp = File(dir, "download.part")
        val md = MessageDigest.getInstance("SHA-256")
        val c = open(info.url)
        try {
            if (c.responseCode != 200) throw Failure("The download could not be started (HTTP ${c.responseCode}).")
            val total = c.contentLengthLong
            if (total > UpdateRules.MAX_APK_BYTES) throw Failure("The file is larger than an Avoenix update can be.")
            var done = 0L
            c.inputStream.use { ins -> tmp.outputStream().use { os ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = ins.read(buf); if (n < 0) break
                    done += n
                    if (done > UpdateRules.MAX_APK_BYTES) throw Failure("The file is larger than an Avoenix update can be.")
                    md.update(buf, 0, n); os.write(buf, 0, n)
                    if (total > 0) onProgress((done * 100 / total).toInt())
                }
            } }
        } catch (e: Failure) { tmp.delete(); throw e }
        catch (e: Exception) { tmp.delete(); throw Failure("The download was interrupted.") }
        finally { c.disconnect() }

        val got = md.digest().joinToString("") { "%02x".format(it) }
        if (!UpdateRules.sameHash(got, info.sha256)) { tmp.delete(); throw Failure("The download does not match the published SHA-256, so it was thrown away. Nothing was installed.") }
        if (info.size > 0 && tmp.length() != info.size) { tmp.delete(); throw Failure("The download is not the size the release lists, so it was thrown away.") }
        if (!tmp.renameTo(out)) { tmp.delete(); throw Failure("The download could not be saved.") }

        verifyPackage(ctx, out, info)
        out
    }

    private fun certHashes(pi: android.content.pm.PackageInfo?): List<String> {
        if (pi == null) return emptyList()
        val sigs = if (Build.VERSION.SDK_INT >= 28) pi.signingInfo?.apkContentsSigners else @Suppress("DEPRECATION") pi.signatures
        return sigs.orEmpty().map { MessageDigest.getInstance("SHA-1").digest(it.toByteArray()).joinToString("") { b -> "%02X".format(b) } }
    }

    @Suppress("DEPRECATION")
    private fun verifyPackage(ctx: Context, apk: File, info: ReleaseInfo) {
        val pm = ctx.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val archive = pm.getPackageArchiveInfo(apk.absolutePath, flags)
        fun bad(why: String): Nothing { apk.delete(); throw Failure(why) }
        if (archive == null) bad("The download is not a readable Android package, so it was thrown away.")
        if (archive.packageName != UpdateRules.PACKAGE) bad("The download is not the Avoenix package, so it was thrown away.")
        if (archive.versionName != info.version) bad("The download is not the version the release lists, so it was thrown away.")
        val theirs = certHashes(archive)
        val mine = certHashes(pm.getPackageInfo(ctx.packageName, flags))
        if (theirs.isEmpty() || mine.isEmpty() || theirs.none { t -> mine.any { UpdateRules.sameCert(it, t) } })
            bad("The download is not signed with the same certificate as the Avoenix you have installed, so it was thrown away.")
        if (info.signingCertSha1 != null && theirs.none { UpdateRules.sameCert(it, info.signingCertSha1) })
            bad("The download is not signed with the certificate named in the release, so it was thrown away.")
    }

    /** Hands a verified package to the system installer. Returns a message when the person must first allow installs from Avoenix. */
    fun install(ctx: Context, apk: File): String? {
        if (Build.VERSION.SDK_INT >= 26 && !ctx.packageManager.canRequestPackageInstalls()) {
            ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + ctx.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return "Allow Avoenix to install apps, then come back and tap Install again."
        }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", apk)
        ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
        return null
    }
}
