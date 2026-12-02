package com.avoenix.app.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.avoenix.app.legal.LegalDoc
import com.avoenix.app.legal.LegalRepo
import com.avoenix.app.legal.MdBlock
import com.avoenix.app.legal.parseMarkdown

/**
 * Lets any screen open a legal document: LegalNav.open("privacy").
 * MainActivity sets [goLegal] so this can switch to the Legal page.
 */
object LegalNav {
    var pending by mutableStateOf<String?>(null)
    var goLegal: (() -> Unit)? = null
    fun open(slug: String) { pending = slug; goLegal?.invoke() }
}

private val groupOrder = listOf("Agreements", "Privacy and data", "Third parties", "Open-source licenses", "Support")
private fun groupRank(g: String) = groupOrder.indexOf(g).let { if (it < 0) groupOrder.size else it }

private fun openUrl(ctx: Context, url: String) {
    try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    catch (_: ActivityNotFoundException) { /* no browser installed: nothing to open */ }
}

/** Terms and policies: documents that work offline, then the ones that live on the website. */
@Composable
fun LegalScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    // The trail of open documents. Empty means the list. Kept as one string so it survives rotation.
    var trailText by rememberSaveable { mutableStateOf(LegalNav.pending.also { LegalNav.pending = null } ?: "") }
    var direct by rememberSaveable { mutableStateOf(trailText.isNotEmpty()) }
    LaunchedEffect(LegalNav.pending) {
        LegalNav.pending?.let { trailText = it; direct = true; LegalNav.pending = null }
    }
    val trail = trailText.split(",").filter { it.isNotEmpty() }
    fun push(slug: String) { trailText = (trail + slug).joinToString(",") }
    fun back() {
        if (trail.isEmpty() || (trail.size == 1 && direct)) onBack()
        else trailText = trail.dropLast(1).joinToString(",")
    }
    BackHandler(enabled = trail.isNotEmpty()) { back() }

    val current = trail.lastOrNull()
    if (current == null) {
        LegalList(onBack = onBack, onOpen = { push(it) })
    } else {
        val doc = remember(current) { LegalRepo.offlineDoc(ctx, current) }
        if (doc == null) {
            // Not bundled: it lives on the website.
            LaunchedEffect(current) { openUrl(ctx, LegalRepo.url(ctx, current)); back() }
            Box(Modifier.fillMaxSize())
        } else {
            LegalDocView(doc, onBack = { back() }, onSlug = { push(it) })
        }
    }
}

@Composable
private fun LegalList(onBack: () -> Unit, onOpen: (String) -> Unit) {
    val ctx = LocalContext.current
    val mode = themeMode()
    val offline = remember { LegalRepo.offline(ctx) }
    val online = remember { LegalRepo.online(ctx) }

    Column(Modifier.fillMaxSize()) {
        AvTopBar("Terms and policies", onBack)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            if (offline.isEmpty()) {
                EmptyState(Icons.Outlined.Description, "Documents not found", "Read them online instead.",
                    "Open website", onAction = { openUrl(ctx, LegalRepo.url(ctx)) })
            }
            offline.groupBy { it.group }.toList().sortedBy { groupRank(it.first) }.forEach { (group, docs) ->
                SectionHeader(group)
                Group {
                    docs.sortedBy { it.order }.forEachIndexed { i, d ->
                        if (i > 0) RowDivider()
                        ListRow(d.title, d.summary, onClick = { onOpen(d.slug) },
                            trailing = { StatusChip("Offline", Semantic.ok(mode)) })
                    }
                }
            }

            SectionHeader("On the website")
            Group {
                online.forEach { d ->
                    ListRow(d.title, d.summary, Icons.AutoMirrored.Outlined.OpenInNew, onClick = { openUrl(ctx, LegalRepo.url(ctx, d.slug)) })
                    RowDivider()
                }
                ListRow("All documents online", LegalRepo.url(ctx).removePrefix("https://"), Icons.AutoMirrored.Outlined.OpenInNew,
                    onClick = { openUrl(ctx, LegalRepo.url(ctx)) })
            }
            Caption("Effective ${LegalRepo.effective(ctx)}")
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun LegalDocView(doc: LegalDoc, onBack: () -> Unit, onSlug: (String) -> Unit) {
    val ctx = LocalContext.current
    val mode = themeMode()
    val blocks = remember(doc) { parseMarkdown(doc.body).filterNot { it is MdBlock.H && it.level == 1 } }
    val latestSlug by rememberUpdatedState(onSlug)
    val onLink: (String) -> Unit = remember(doc) {
        { href ->
            when {
                href.startsWith("/") -> {
                    val slug = href.removePrefix("/").substringBefore('#')
                    if (LegalRepo.isOffline(ctx, slug)) latestSlug(slug) else openUrl(ctx, LegalRepo.url(ctx, slug))
                }
                href.startsWith("mailto:") -> runCatching { ctx.startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse(href)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                else -> openUrl(ctx, href)
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        AvTopBar(doc.title, onBack)
        SelectionContainer(Modifier.weight(1f)) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(doc.summary, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.padding(top = 10.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    StatusChip("Offline", Semantic.ok(mode))
                    Spacer(Modifier.width(10.dp))
                    Text("Version ${doc.version} · updated ${doc.updated}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                MdView(blocks, onLink)
                Spacer(Modifier.height(20.dp))
                SecondaryButton("Read the latest online", Modifier.fillMaxWidth(), Icons.AutoMirrored.Outlined.OpenInNew) { openUrl(ctx, LegalRepo.url(ctx, doc.slug)) }
                Spacer(Modifier.height(28.dp))
            }
        }
    }
}

@Composable
private fun MdView(blocks: List<MdBlock>, onLink: (String) -> Unit) {
    val link = MaterialTheme.colorScheme.primary
    val codeBg = MaterialTheme.colorScheme.surfaceContainerHighest
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val type = MaterialTheme.typography
    fun inline(s: String): AnnotatedString = buildAnnotatedString { appendInline(s, link, codeBg, onLink) }

    blocks.forEach { b ->
        when (b) {
            is MdBlock.H -> Text(inline(b.text), style = if (b.level == 2) type.titleMedium else type.titleSmall,
                modifier = Modifier.padding(top = if (b.level == 2) 22.dp else 16.dp, bottom = 6.dp))
            is MdBlock.P -> Text(inline(b.text), style = type.bodyMedium, modifier = Modifier.padding(vertical = 5.dp))
            is MdBlock.L -> Column(Modifier.padding(vertical = 4.dp)) {
                b.items.forEachIndexed { n, item ->
                    Row(Modifier.padding(vertical = 3.dp)) {
                        Text(if (b.ordered) "${n + 1}." else "•", style = type.bodyMedium, color = muted, modifier = Modifier.width(24.dp))
                        Text(inline(item), style = type.bodyMedium, modifier = Modifier.weight(1f))
                    }
                }
            }
            is MdBlock.T -> Column(Modifier.padding(vertical = 6.dp)) {
                // A table becomes one card per row, which reads better on a phone than a wide grid.
                b.rows.forEach { row ->
                    Group(Modifier.padding(bottom = 8.dp)) {
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                            Text(inline(row.firstOrNull().orEmpty()), style = type.titleSmall)
                            row.drop(1).forEachIndexed { k, cell ->
                                Text(b.head.getOrElse(k + 1) { "" }, style = type.bodySmall, color = muted, modifier = Modifier.padding(top = 8.dp))
                                Text(inline(cell), style = type.bodyMedium)
                            }
                        }
                    }
                }
            }
            is MdBlock.Code -> Box(Modifier.padding(vertical = 8.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(codeBg).padding(12.dp)) {
                Text(b.text, style = type.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 16.sp))
            }
            is MdBlock.Q -> Row(Modifier.padding(vertical = 6.dp).height(IntrinsicSize.Min)) {
                Box(Modifier.width(3.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outline))
                Text(inline(b.text), style = type.bodyMedium, color = muted, modifier = Modifier.padding(start = 12.dp))
            }
            MdBlock.Rule -> HorizontalDivider(Modifier.padding(vertical = 14.dp), color = MaterialTheme.colorScheme.outline)
        }
    }
}

private fun AnnotatedString.Builder.appendInline(s: String, link: Color, codeBg: Color, onLink: (String) -> Unit) {
    var i = 0
    while (i < s.length) {
        val c = s[i]
        if (c == '`') {
            val e = s.indexOf('`', i + 1)
            if (e > i) {
                withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBg)) { append(s.substring(i + 1, e)) }
                i = e + 1; continue
            }
        } else if (c == '[') {
            val mid = s.indexOf("](", i + 1)
            val end = if (mid > 0) s.indexOf(')', mid + 2) else -1
            if (mid > 0 && end > 0) {
                val label = s.substring(i + 1, mid); val href = s.substring(mid + 2, end)
                val style = TextLinkStyles(SpanStyle(color = link, textDecoration = TextDecoration.Underline))
                withLink(LinkAnnotation.Clickable(tag = href, styles = style, linkInteractionListener = { onLink(href) })) { append(label) }
                i = end + 1; continue
            }
        } else if (c == '*' && s.startsWith("**", i)) {
            val e = s.indexOf("**", i + 2)
            if (e > 0) {
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { appendInline(s.substring(i + 2, e), link, codeBg, onLink) }
                i = e + 2; continue
            }
        } else if (c == '*' && i + 1 < s.length && s[i + 1] != ' ') {
            val e = s.indexOf('*', i + 1)
            if (e > i + 1) {
                withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { appendInline(s.substring(i + 1, e), link, codeBg, onLink) }
                i = e + 1; continue
            }
        }
        append(c); i++
    }
}

/** One line for sign-in screens: "By continuing you agree to the Terms of Use and Privacy Policy." */
@Composable
fun LegalConsentLine(modifier: Modifier = Modifier) {
    val link = MaterialTheme.colorScheme.primary
    val style = TextLinkStyles(SpanStyle(color = link, textDecoration = TextDecoration.Underline))
    val text = buildAnnotatedString {
        append("By continuing you agree to the ")
        withLink(LinkAnnotation.Clickable("terms", style) { LegalNav.open("terms") }) { append("Terms of Use") }
        append(" and the ")
        withLink(LinkAnnotation.Clickable("privacy", style) { LegalNav.open("privacy") }) { append("Privacy Policy") }
        append(".")
    }
    Text(text, style = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant), modifier = modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp))
}

/** Links to the disclosures that belong with the permissions. */
@Composable
fun PermissionLegalLinks() {
    SectionHeader("Read the disclosures")
    Group {
        ListRow("Permissions explained", "Every permission and why", onClick = { LegalNav.open("permissions") })
        RowDivider()
        ListRow("Accessibility service", "What it reads and what it never does", onClick = { LegalNav.open("accessibility-disclosure") })
        RowDivider()
        ListRow("Notification access", "What is read, and what is never kept", onClick = { LegalNav.open("notification-access") })
        RowDivider()
        ListRow("Screen capture and microphone", "Recording, audio and other people", onClick = { LegalNav.open("screen-capture-and-audio") })
        RowDivider()
        ListRow("Privacy Policy", "The full policy", onClick = { LegalNav.open("privacy") })
    }
    Spacer(Modifier.height(16.dp))
}
