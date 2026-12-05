package com.avoenix.app.legal

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Reads the legal documents that Gradle copies from the repo's /legal folder into the app's assets:
 *   assets/legal/ (the .md files)  documents that work offline (legal/app)
 *   assets/legal/config.json site address, owner, contact (legal/config.json)
 *   assets/legal/online.json titles of website-only documents (made from legal/web)
 * Nothing here needs the internet.
 */
object LegalRepo {
    private const val DIR = "legal"
    const val FALLBACK_SITE = "https://avoenix.vercel.app"

    @Volatile private var cfg: Map<String, String>? = null
    @Volatile private var offlineDocs: List<LegalDoc>? = null
    @Volatile private var onlineDocs: List<LegalDoc>? = null

    private fun read(ctx: Context, path: String): String =
        ctx.applicationContext.assets.open(path).bufferedReader().use { it.readText() }

    fun config(ctx: Context): Map<String, String> = cfg ?: runCatching {
        val o = JSONObject(read(ctx, "$DIR/config.json"))
        o.keys().asSequence().associateWith { o.optString(it) }
    }.getOrDefault(emptyMap()).also { cfg = it }

    fun site(ctx: Context): String = config(ctx)["site"]?.trimEnd('/')?.ifBlank { null } ?: FALLBACK_SITE
    fun effective(ctx: Context): String = config(ctx)["effective"].orEmpty()
    fun url(ctx: Context, slug: String? = null): String = if (slug.isNullOrBlank()) site(ctx) else "${site(ctx)}/$slug"

    /** Documents bundled in the app, in reading order. */
    fun offline(ctx: Context): List<LegalDoc> = offlineDocs ?: run {
        val vars = config(ctx)
        val names = runCatching { ctx.applicationContext.assets.list(DIR)?.toList() }.getOrNull().orEmpty()
        names.filter { it.endsWith(".md") }.mapNotNull { n ->
            runCatching { parseDocText(read(ctx, "$DIR/$n"), n.removeSuffix(".md"), true, vars) }.getOrNull()
        }.sortedWith(compareBy({ it.group }, { it.order })).also { offlineDocs = it }
    }

    /** Website-only documents: title and summary only, the text lives on the site. */
    fun online(ctx: Context): List<LegalDoc> = onlineDocs ?: runCatching {
        val a = JSONArray(read(ctx, "$DIR/online.json"))
        (0 until a.length()).map { a.getJSONObject(it) }.map {
            LegalDoc(it.getString("slug"), it.getString("title"), it.optString("summary"), it.optString("group", "Support"),
                it.optInt("order", 99), it.optString("version"), it.optString("updated"), false, "")
        }.sortedBy { it.order }
    }.getOrDefault(emptyList()).also { onlineDocs = it }

    fun offlineDoc(ctx: Context, slug: String): LegalDoc? = offline(ctx).firstOrNull { it.slug == slug }
    fun isOffline(ctx: Context, slug: String) = offlineDoc(ctx, slug) != null
}
