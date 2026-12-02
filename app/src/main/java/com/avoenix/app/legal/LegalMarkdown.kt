package com.avoenix.app.legal

/**
 * Pure Kotlin (no Android) so it can be unit tested. Reads the small Markdown subset used by the files in /legal:
 * front matter, headings 1 to 3, paragraphs, bullet and numbered lists, tables, code fences, quotes and rules.
 */
sealed interface MdBlock {
    data class H(val level: Int, val text: String) : MdBlock
    data class P(val text: String) : MdBlock
    data class L(val items: List<String>, val ordered: Boolean) : MdBlock
    data class T(val head: List<String>, val rows: List<List<String>>) : MdBlock
    data class Code(val text: String) : MdBlock
    data class Q(val text: String) : MdBlock
    data object Rule : MdBlock
}

data class LegalDoc(
    val slug: String, val title: String, val summary: String, val group: String, val order: Int,
    val version: String, val updated: String, val inApp: Boolean, val body: String
)

class FrontMatter(val meta: Map<String, String>, val body: String)

fun splitFrontMatter(raw: String): FrontMatter? {
    val text = raw.replace("\r\n", "\n")
    if (!text.startsWith("---\n")) return null
    val end = text.indexOf("\n---", 4)
    if (end < 0) return null
    val meta = text.substring(4, end).lines().mapNotNull { l ->
        val i = l.indexOf(':'); if (i > 0) l.substring(0, i).trim() to l.substring(i + 1).trim() else null
    }.toMap()
    return FrontMatter(meta, text.substring(end + 4).removePrefix("\n"))
}

private val placeholder = Regex("\\{\\{(\\w+)}}")

fun fillPlaceholders(s: String, vars: Map<String, String>): String =
    placeholder.replace(s) { vars[it.groupValues[1]] ?: it.value }

fun unknownPlaceholders(s: String, vars: Map<String, String>): List<String> =
    placeholder.findAll(s).map { it.groupValues[1] }.filter { it !in vars }.distinct().toList()

val REQUIRED_FIELDS = listOf("title", "summary", "group", "order", "version", "updated")

/** Returns null when the file has no front matter or lacks a required field. */
fun parseDocText(raw: String, slug: String, inApp: Boolean, vars: Map<String, String>): LegalDoc? {
    val fm = splitFrontMatter(raw) ?: return null
    if (REQUIRED_FIELDS.any { fm.meta[it].isNullOrBlank() }) return null
    return LegalDoc(
        slug, fm.meta.getValue("title"), fm.meta.getValue("summary"), fm.meta.getValue("group"),
        fm.meta.getValue("order").toIntOrNull() ?: 99, fm.meta.getValue("version"), fm.meta.getValue("updated"),
        inApp, fillPlaceholders(fm.body, vars)
    )
}

private val headingRe = Regex("^(#{1,3})\\s+(.*)$")
private val ulRe = Regex("^[-*]\\s+")
private val olRe = Regex("^\\d+\\.\\s+")
private val tableSepRe = Regex("^\\|?\\s*:?-+")
private val ruleRe = Regex("^---+$")

private fun startsBlock(l: String) =
    headingRe.matches(l) || l.startsWith("```") || l.startsWith(">") || l.startsWith("|") ||
        ulRe.containsMatchIn(l) || olRe.containsMatchIn(l) || ruleRe.matches(l.trim())

private fun cells(l: String) = l.trim().removePrefix("|").removeSuffix("|").split("|").map { it.trim() }

fun parseMarkdown(src: String): List<MdBlock> {
    val lines = src.replace("\r\n", "\n").split("\n")
    val out = mutableListOf<MdBlock>()
    var i = 0
    while (i < lines.size) {
        val l = lines[i]
        if (l.isBlank()) { i++; continue }
        if (l.startsWith("```")) {
            val buf = mutableListOf<String>(); i++
            while (i < lines.size && !lines[i].startsWith("```")) buf.add(lines[i++])
            i++; out.add(MdBlock.Code(buf.joinToString("\n"))); continue
        }
        val h = headingRe.matchEntire(l)
        if (h != null) { out.add(MdBlock.H(h.groupValues[1].length, h.groupValues[2])); i++; continue }
        if (ruleRe.matches(l.trim())) { out.add(MdBlock.Rule); i++; continue }
        if (l.startsWith(">")) {
            val buf = mutableListOf<String>()
            while (i < lines.size && lines[i].startsWith(">")) buf.add(lines[i++].removePrefix(">").trim())
            out.add(MdBlock.Q(buf.joinToString(" "))); continue
        }
        if (l.startsWith("|") && i + 1 < lines.size && tableSepRe.containsMatchIn(lines[i + 1])) {
            val head = cells(l); i += 2
            val rows = mutableListOf<List<String>>()
            while (i < lines.size && lines[i].startsWith("|")) rows.add(cells(lines[i++]))
            out.add(MdBlock.T(head, rows)); continue
        }
        val ul = ulRe.containsMatchIn(l); val ol = olRe.containsMatchIn(l)
        if (ul || ol) {
            val re = if (ul) ulRe else olRe
            val items = mutableListOf<String>()
            while (i < lines.size && re.containsMatchIn(lines[i])) items.add(lines[i++].replaceFirst(re, ""))
            out.add(MdBlock.L(items, ordered = ol)); continue
        }
        val buf = mutableListOf<String>()
        while (i < lines.size && lines[i].isNotBlank() && !startsBlock(lines[i])) buf.add(lines[i++])
        if (buf.isEmpty()) buf.add(lines[i++])
        out.add(MdBlock.P(buf.joinToString(" ")))
    }
    return out
}

/** Slugs a document links to with [text](/slug). */
fun internalLinks(src: String): List<String> =
    Regex("\\]\\(/([a-z0-9-]+)(?:#[^)]*)?\\)").findAll(src).map { it.groupValues[1] }.distinct().toList()
