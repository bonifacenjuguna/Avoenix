package com.avoenix.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.util.lerp
import kotlin.math.absoluteValue
import kotlinx.coroutines.launch
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.platform.LocalContext
import com.avoenix.app.account.Accounts
import com.avoenix.app.account.AvatarRefs
import com.avoenix.app.core.*
import com.avoenix.app.storage.MediaItem

fun appVersionName(ctx: android.content.Context): String =
    runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "0.0.2"

// ======================================================================================================
// Activity and History: the one place where everything that happened is listed
// ======================================================================================================

@Composable
fun ActivityScreen(vm: LibraryViewModel, onBack: () -> Unit, openItem: (MediaItem) -> Unit, openLibrary: () -> Unit) {
    val mode = themeMode()
    val activity by Core.activity.collectAsStateWithLifecycle()
    val runs by Core.runs.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    var runDetail by remember { mutableStateOf<RunRecord?>(null) }
    val observations by Core.observations.collectAsStateWithLifecycle()
    val lib by vm.state.collectAsStateWithLifecycle()
    var tab by remember { mutableIntStateOf(0) }
    var sev by remember { mutableStateOf<Severity?>(null) }
    val tabs = listOf("Events", "Flow runs", "Observed", "Captures")

    Column(Modifier.fillMaxSize()) {
        AvTopBar("Activity and History", onBack) {
            if (tab != 3) TextButton(onClick = {
                when (tab) { 0 -> Core.clearActivity(); 1 -> Core.clearRuns(); else -> Core.clearObservations() }
            }) { Text("Clear") }
        }
        ScrollableTabRow(selectedTabIndex = tab, containerColor = Color.Transparent, edgePadding = 8.dp) {
            tabs.forEachIndexed { i, t -> Tab(selected = tab == i, onClick = { tab = i }, text = { Text(t) }) }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp)) {
            when (tab) {
                0 -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(sev == null, { sev = null }, label = { Text("All") })
                        Severity.entries.forEach { s -> FilterChip(sev == s, { sev = s }, label = { Text(s.name.lowercase().replaceFirstChar { it.uppercase() }) }) }
                    }
                    Spacer(Modifier.height(10.dp))
                    val list = activity.filter { sev == null || it.severity == sev }
                    if (list.isEmpty()) EmptyState(Icons.Outlined.History, "Nothing here", "Engine events appear as they happen.")
                    else Group {
                        list.take(150).forEachIndexed { i, e ->
                            if (i > 0) RowDivider()
                            ListRow(e.message, "${fmtTime(e.time)} · ${e.engine.label}", trailing = {
                                if (e.severity != Severity.INFO) StatusChip(e.severity.name.lowercase(), if (e.severity == Severity.ERROR) Semantic.danger(mode) else Semantic.warn(mode))
                            })
                        }
                    }
                }
                1 -> if (runs.isEmpty()) EmptyState(Icons.Outlined.AccountTree, "No flow runs", "Run a flow from Automate.")
                else Column {
                    Group {
                        runs.forEachIndexed { i, r ->
                            if (i > 0) RowDivider()
                            ListRow(r.workflowName, "${fmtTime(r.time)} · ${r.detail}" + if (r.steps.isNotEmpty()) " · ${r.steps.size} steps" else "", onClick = { runDetail = r }, trailing = {
                                StatusChip(if (r.success) "OK" else "Failed", if (r.success) Semantic.ok(mode) else Semantic.warn(mode))
                            })
                        }
                    }
                    Caption("Tap a run to see each step. The history is kept on this phone, encrypted, and holds no text read from the screen.")
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { shareRunLog(ctx, RunLog.export(runs, anonymise = true) { fmtTime(it) }) }, modifier = Modifier.weight(1f)) { Text("Share, names hidden") }
                        OutlinedButton(onClick = { shareRunLog(ctx, RunLog.export(runs, anonymise = false) { fmtTime(it) }) }, modifier = Modifier.weight(1f)) { Text("Share with names") }
                    }
                    Caption("Shared text goes through the same redaction as the crash report: no emails, numbers or addresses.")
                    runDetail?.let { RunDetailDialog(it) { runDetail = null } }
                }
                2 -> if (observations.isEmpty()) EmptyState(Icons.Outlined.Visibility, "No observations", "Start observation from the overlay.")
                else Group {
                    observations.take(100).forEachIndexed { i, o ->
                        if (i > 0) RowDivider()
                        ListRow(o.packageName, "${fmtTime(o.time)} · ${o.eventType}" + if (o.texts.isNotEmpty()) "\n" + o.texts.joinToString(" | ").take(160) else "")
                    }
                }
                else -> {
                    val recent = lib.items.sortedByDescending { it.dateMs }.take(40)
                    if (recent.isEmpty()) EmptyState(Icons.Outlined.PhotoLibrary, if (lib.loading) "Loading" else "No captures yet",
                        "Screenshots and recordings you make are listed here.", "Open Library", onAction = openLibrary)
                    else {
                        Group {
                            recent.forEachIndexed { i, m ->
                                if (i > 0) RowDivider()
                                Row(Modifier.fillMaxWidth().clickable { openItem(m) }.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Thumb(m, Modifier.size(52.dp).clip(RoundedCornerShape(8.dp)))
                                    Spacer(Modifier.width(14.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(m.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1)
                                        Text("${if (m.isVideo) "Recording" else "Screenshot"} · ${fmtDate(m.dateMs)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                        TextButton(onClick = openLibrary, modifier = Modifier.padding(top = 4.dp)) { Text("Manage in Library") }
                    }
                }
            }
        }
    }
}

// ======================================================================================================
// Settings: a hub. Account on top, then everything grouped by what it is for. Each row opens its own page.
// ======================================================================================================

@Composable
fun SettingsScreen(go: (Dest) -> Unit) {
    val ctx = LocalContext.current
    val theme by Core.theme.collectAsStateWithLifecycle()
    val account by Accounts.state.collectAsStateWithLifecycle()
    val apps = Core.store.selectedApps.size
    val tick = rememberTick(1500)
    val attention = remember(tick) { Engine.entries.count { e -> Core.store.engineEnabled(e) && Core.status(ctx, e) == EngineStatus.AUTH_REQUIRED } }
    val me = account.active

    Column(Modifier.fillMaxSize()) {
        AvTopBar("Settings")
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            Spacer(Modifier.height(8.dp))
            Group {
                Row(Modifier.fillMaxWidth().clickable { go(Dest.ACCOUNT) }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Avatar(me?.avatar ?: AvatarRefs.DEFAULT, 56.dp, pictureUrl = me?.pictureUrl, refreshKey = me?.updatedAt ?: 0L)
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(me?.displayName ?: "Sign in to Avoenix", style = MaterialTheme.typography.titleMedium, maxLines = 1)
                        if (me != null) {
                            Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("Signed in with", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                me.linkedProviders.forEach { lp ->
                                    Spacer(Modifier.width(8.dp))
                                    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHighest, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)) {
                                        Row(Modifier.padding(start = 6.dp, end = 10.dp, top = 3.dp, bottom = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                                            ProviderLogo(lp.provider, 14.dp)
                                            Spacer(Modifier.width(5.dp))
                                            Text(lp.provider.label, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                                        }
                                    }
                                }
                            }
                        } else {
                            Text(
                                if (account.localAccountCount > 0) "Welcome back" else "Optional",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1
                            )
                        }
                    }
                    Icon(Icons.Outlined.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                }
            }

            SectionHeader("Personalise")
            Group {
                ListRow("Appearance", theme.label, Icons.Outlined.Palette, onClick = { go(Dest.APPEARANCE) })
                RowDivider()
                ListRow("Supported Apps", if (apps == 0) "None selected yet" else "$apps selected", Icons.Outlined.Apps, onClick = { go(Dest.APPS) })
            }

            SectionHeader("Privacy and access")
            Group {
                ListRow("Permission Centre", if (attention > 0) "$attention need${if (attention == 1) "s" else ""} attention" else "Engines, permissions and what is collected",
                    Icons.Outlined.Shield, onClick = { go(Dest.PERMISSIONS) })
                RowDivider()
                ListRow("Notifications", "What Avoenix shows, and notification rules", Icons.Outlined.NotificationsActive, onClick = { go(Dest.NOTIFICATIONS) })
                RowDivider()
                ListRow("Security and lock", if (Core.store.appLockEnabled) "Lock is on" else "Fingerprint, face or screen lock, encryption, emergency stop", Icons.Outlined.Lock, onClick = { go(Dest.SECURITY) })
            }

            SectionHeader("Your data")
            Group {
                ListRow("Backup and restore", "Save or bring back flows and settings", Icons.Outlined.SettingsBackupRestore, onClick = { go(Dest.BACKUP) })
                RowDivider()
                ListRow("Automatic backups", if (Core.store.autoBackupOn) "On" else "Off", Icons.Outlined.Backup, onClick = { go(Dest.AUTO_BACKUP) })
            }

            SectionHeader("Support")
            Group {
                ListRow("Help", "Getting started and troubleshooting", Icons.Outlined.Lightbulb, onClick = { go(Dest.HELP) })
                RowDivider()
                ListRow("Keep Avoenix running", "Battery settings that stop flows from being cut off", Icons.Outlined.BatteryChargingFull, onClick = { go(Dest.RELIABILITY) })
                RowDivider()
                ListRow("Check for updates", "Only when you ask. Verified before you install", Icons.Outlined.SystemUpdate, onClick = { go(Dest.UPDATES) })
                RowDivider()
                ListRow("Replay the tour", "A short walk through Avoenix", Icons.Outlined.Lightbulb, onClick = { TourNav.show() })
                RowDivider()
                ListRow("Developer", "Crash report, diagnostics, event log", DevCodeIcon, onClick = { go(Dest.DEVELOPER) })
                RowDivider()
                ListRow("About", "Version, device and stored data", Icons.Outlined.Info, onClick = { go(Dest.ABOUT) })
                RowDivider()
                ListRow("Terms and policies", "Terms, privacy, licences and disclosures", Icons.Outlined.Gavel, onClick = { go(Dest.LEGAL) })
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** The three looks, left to right. "Device default" is a switch below them: it simply picks Light or Dark for you. */
private val themeOrder = listOf(ThemeMode.LIGHT, ThemeMode.DARK, ThemeMode.AMOLED)

@Composable
fun AppearanceScreen(onBack: () -> Unit) {
    val theme by Core.theme.collectAsStateWithLifecycle()
    val systemDark by Core.systemDark.collectAsStateWithLifecycle()
    val matchDevice = theme == ThemeMode.SYSTEM
    val shown = if (matchDevice) (if (systemDark) ThemeMode.DARK else ThemeMode.LIGHT) else theme
    val shownPage = themeOrder.indexOf(shown).coerceAtLeast(0)
    val pager = rememberPagerState(initialPage = shownPage) { themeOrder.size }
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current

    // Every change from this screen slides: the old look leaves in the direction of travel (left to right order is Light, Dark, AMOLED).
    fun applyTheme(target: ThemeMode) {
        val from = themeOrder.indexOf(com.avoenix.app.core.Tokens.resolve(Core.theme.value))
        val to = themeOrder.indexOf(com.avoenix.app.core.Tokens.resolve(target))
        ThemeTransition.run(ctx, towardsLeft = to > from, enabled = from >= 0 && to >= 0 && from != to) { Core.setTheme(target) }
    }

    // Swiping picks the theme as soon as a page settles, so the whole app changes under your thumb.
    LaunchedEffect(pager, matchDevice) {
        snapshotFlow { pager.settledPage }.collect { p ->
            if (!matchDevice && Core.theme.value != themeOrder[p]) applyTheme(themeOrder[p])
        }
    }
    // A change made some other way (the switch below, a restored backup) moves the carousel to match.
    LaunchedEffect(shownPage) { if (pager.currentPage != shownPage) pager.animateScrollToPage(shownPage) }

    Column(Modifier.fillMaxSize()) {
        AvTopBar("Appearance", onBack)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Spacer(Modifier.height(8.dp))
            HorizontalPager(
                state = pager, userScrollEnabled = !matchDevice, modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 40.dp), pageSpacing = 12.dp
            ) { page ->
                val m = themeOrder[page]
                val offset = ((pager.currentPage - page) + pager.currentPageOffsetFraction).absoluteValue.coerceIn(0f, 1f)
                ThemePage(
                    m, selected = shown == m,
                    modifier = Modifier
                        .graphicsLayer { val sc = lerp(0.9f, 1f, 1f - offset); scaleX = sc; scaleY = sc; alpha = lerp(0.55f, 1f, 1f - offset) }
                        .clickable(enabled = !matchDevice) { scope.launch { pager.animateScrollToPage(page) } }
                )
            }
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                themeOrder.forEachIndexed { i, _ ->
                    val on = i == pager.currentPage
                    Box(
                        Modifier.padding(horizontal = 3.dp).height(8.dp).width(if (on) 22.dp else 8.dp).clip(CircleShape)
                            .background(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)
                    )
                }
            }
            Column(Modifier.padding(horizontal = 16.dp)) {
                Spacer(Modifier.height(20.dp))
                Group {
                    SwitchRow("Match device", "Follows your phone's light or dark mode", matchDevice) { on -> applyTheme(if (on) ThemeMode.SYSTEM else shown) }
                }
                Caption(if (matchDevice) "Turn off Match device to choose a look." else "Swipe left or right to change the look.")

                SectionHeader("Haptics")
                var hapticsOn by remember { mutableStateOf(Core.store.hapticsOn) }
                var level by remember { mutableStateOf(Core.store.hapticsLevel) }
                Group {
                    SwitchRow("Haptic feedback", "A small vibration for taps and finished flows", hapticsOn) { on ->
                        hapticsOn = on; Core.store.hapticsOn = on
                    }
                    if (hapticsOn) {
                        RowDivider()
                        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            listOf(1 to "Light", 2 to "Medium", 3 to "Strong").forEach { (n, label) ->
                                val pick = { level = n; Core.store.hapticsLevel = n; com.avoenix.app.core.Haptics.play(ctx, com.avoenix.app.core.Haptic.CLICK, n) }
                                val pad = PaddingValues(horizontal = 4.dp)
                                if (level == n) Button(onClick = pick, modifier = Modifier.weight(1f), contentPadding = pad) { Text(label, maxLines = 1, softWrap = false) }
                                else OutlinedButton(onClick = pick, modifier = Modifier.weight(1f), contentPadding = pad) { Text(label, maxLines = 1, softWrap = false) }
                            }
                        }
                        RowDivider()
                        ListRow("Try it", "Plays the finished-flow pattern", onClick = { com.avoenix.app.core.Haptics.play(ctx, com.avoenix.app.core.Haptic.SUCCESS) })
                    }
                }
                HelpLink("haptics", "About haptic feedback")
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

private fun themeBlurb(m: ThemeMode) = when (m) {
    ThemeMode.SYSTEM -> "Follows your phone"
    ThemeMode.DARK -> "Soft blue-grey"
    ThemeMode.AMOLED -> "True black, easy on OLED"
    ThemeMode.LIGHT -> "Bright, high contrast"
}

@Composable
private fun ThemePage(m: ThemeMode, selected: Boolean, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier.clip(shape).background(cs.surfaceContainerLow)
            .border(if (selected) 2.dp else 1.dp, if (selected) cs.primary else cs.outline, shape).padding(12.dp)
    ) {
        ThemePreview(Tokens.of(m), Modifier.fillMaxWidth().height(250.dp).clip(RoundedCornerShape(14.dp)))
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(m.label, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                Text(themeBlurb(m), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1)
            }
            if (selected) Icon(Icons.Outlined.CheckCircle, "Selected", tint = cs.primary, modifier = Modifier.size(22.dp))
        }
    }
}

/** A small sketch of the app (top bar, a card, two switch rows, a bottom bar) drawn in one theme's own colours. */
@Composable
private fun ThemePreview(t: Tokens.Set, modifier: Modifier) {
    val bar = RoundedCornerShape(5.dp)
    val card = RoundedCornerShape(12.dp)
    Column(modifier.background(Color(t.bg)).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.fillMaxWidth(0.45f).height(10.dp).clip(bar).background(Color(t.text)))
        Row(
            Modifier.fillMaxWidth().clip(card).background(Color(t.surface)).border(1.dp, Color(t.stroke), card).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.size(28.dp).clip(CircleShape).background(Color(t.accent)))
            Spacer(Modifier.width(10.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.width(90.dp).height(8.dp).clip(bar).background(Color(t.text)))
                Box(Modifier.width(60.dp).height(6.dp).clip(bar).background(Color(t.muted)))
            }
        }
        repeat(2) { i ->
            Row(
                Modifier.fillMaxWidth().clip(card).background(Color(t.surface)).border(1.dp, Color(t.stroke), card).padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.width(if (i == 0) 110.dp else 80.dp).height(8.dp).clip(bar).background(Color(t.text)))
                Spacer(Modifier.weight(1f))
                Box(Modifier.width(34.dp).height(18.dp).clip(CircleShape).background(Color(if (i == 0) t.accent else t.raisedHigh)))
            }
        }
        Spacer(Modifier.weight(1f))
        Row(Modifier.fillMaxWidth().clip(card).background(Color(t.surface)).padding(8.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            repeat(4) { j -> Box(Modifier.size(width = if (j == 0) 36.dp else 18.dp, height = 18.dp).clip(CircleShape).background(Color(if (j == 0) t.accent else t.raisedHigh))) }
        }
    }
}


/** Every step of one run: what it was, how it went and how long it took. Never shows variable values or text read from the screen. */
@Composable
private fun RunDetailDialog(r: RunRecord, onClose: () -> Unit) {
    val mode = themeMode()
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(r.workflowName, maxLines = 2) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("${fmtTime(r.time)} · ${if (r.success) "Succeeded" else "Failed"}", style = MaterialTheme.typography.bodyMedium)
                if (r.detail.isNotBlank()) Text(r.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (r.steps.isEmpty()) Text("This run was recorded before step details were kept.", style = MaterialTheme.typography.bodySmall)
                r.steps.forEachIndexed { i, s ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${i + 1}.", Modifier.width(26.dp), style = MaterialTheme.typography.bodySmall)
                        Column(Modifier.weight(1f)) {
                            Text(s.label, style = MaterialTheme.typography.bodyMedium)
                            Text("${s.ms} ms", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        StatusChip(RunLog.resultWord(s.result).lowercase(), when (s.result) { 1 -> Semantic.ok(mode); 2 -> Semantic.danger(mode); else -> Semantic.warn(mode) })
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Close") } }
    )
}

private fun shareRunLog(ctx: android.content.Context, text: String) {
    runCatching {
        val dir = java.io.File(ctx.cacheDir, "share").apply { mkdirs() }
        val f = java.io.File(dir, "avoenix-run-history.txt").apply { writeText(text) }
        val uri = androidx.core.content.FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
        ctx.startActivity(android.content.Intent.createChooser(
            android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_STREAM, uri)
                .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share run history"))
    }.onFailure { android.widget.Toast.makeText(ctx, "Could not share the run history.", android.widget.Toast.LENGTH_SHORT).show() }
}
