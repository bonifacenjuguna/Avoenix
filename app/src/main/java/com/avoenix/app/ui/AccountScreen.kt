package com.avoenix.app.ui

import android.content.Context
import android.content.ContextWrapper
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avoenix.app.BuildConfig
import com.avoenix.app.R
import com.avoenix.app.account.*
import kotlinx.coroutines.launch
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import com.avoenix.app.core.Tokens
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The profile picture. Order: a photo the person picked on this phone ("file:..."), then the provider's picture, then Avo.
 * [refreshKey] (the account's updatedAt) makes a freshly saved photo reload even though its file name never changes.
 */
@Composable
fun Avatar(ref: String, size: Dp, modifier: Modifier = Modifier, pictureUrl: String? = null, refreshKey: Long = 0L) {
    val ctx = LocalContext.current
    val isFile = AvatarRefs.isFile(ref)
    // first = finished loading, second = the photo (null when the file is missing)
    val custom by produceState(initialValue = !isFile to (null as androidx.compose.ui.graphics.ImageBitmap?), ref, refreshKey) {
        value = if (isFile) true to kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { AvatarFiles.load(ctx, ref) }?.asImageBitmap()
        else true to null
    }
    // Provider picture, cached on the phone. Shows Avo while loading, offline, or when there is no picture.
    val provider by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, pictureUrl) {
        value = pictureUrl?.let { u ->
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { AvatarCache.load(ctx, u) }?.asImageBitmap()
        }
    }
    Box(modifier.size(size).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest), Alignment.Center) {
        val (loaded, photo) = custom
        val bmp = photo ?: if (loaded) provider else null
        if (bmp != null) Image(bmp, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
        else if (loaded) Image(painterResource(R.drawable.ic_avatar_avo), null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
    }
}

/**
 * Google's logo must be its official artwork, unaltered: res/drawable/ic_google_logo.xml is that artwork and is shown
 * in full colour. If the file is ever missing, a neutral icon is shown instead of an imitation.
 */
@Composable
fun ProviderLogo(provider: Provider, size: Dp = 22.dp) {
    val ctx = LocalContext.current
    val id = remember(provider) { ctx.resources.getIdentifier(provider.logoResName, "drawable", ctx.packageName) }
    if (id != 0) Image(painterResource(id), null, Modifier.size(size))
    else Icon(Icons.Outlined.AccountCircle, null, Modifier.size(size), tint = MaterialTheme.colorScheme.onSurfaceVariant)
}

private tailrec fun Context.asComponentActivity(): ComponentActivity? = when (this) {
    is ComponentActivity -> this
    is ContextWrapper -> baseContext.asComponentActivity()
    else -> null
}

@Composable
fun AccountScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val activity = remember(ctx) { ctx.asComponentActivity() }
    val state by Accounts.state.collectAsStateWithLifecycle()
    val busy by Accounts.busy.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val mode = themeMode()
    var editing by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    var confirmUnlink by remember { mutableStateOf<Provider?>(null) }
    var confirmSignOut by remember { mutableStateOf(false) }
    var confirmServerDelete by remember { mutableStateOf(false) }
    // signing out or removing the server record can ask for the fingerprint / face / screen lock again, if the person chose that in Security
    fun accountStepUp(reason: String, go: () -> Unit) {
        val a = com.avoenix.app.security.Biometrics.activityOf(ctx)
        if (a != null) com.avoenix.app.security.AppLock.stepUp(a, com.avoenix.app.security.StepUp.ACCOUNT, reason, go) else go()
    }
    var showMemberSince by remember { mutableStateOf(false) }
    var photoSheet by remember { mutableStateOf(false) }
    var photoBusy by remember { mutableStateOf(false) }
    fun report(r: ActionResult) {
        if (r.shouldShow) Toast.makeText(ctx, r.message, if (r.isError) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
    }
    fun begin(p: Provider, link: Boolean) {
        val a = activity ?: return report(ActionResult(ActionResult.Kind.ERROR, "Sign-in could not start from here."))
        scope.launch { report(if (link) Accounts.link(a, p) else Accounts.signIn(a, p)) }
    }

    // Android's photo picker: no storage permission needed, and the app only ever sees the one picture that was chosen.
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            photoBusy = true
            try { report(Accounts.updateAvatar(ctx, uri)) } finally { photoBusy = false }
        }
    }

    val me = state.active
    Column(Modifier.fillMaxSize()) {
        AvTopBar("Account", onBack)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            if (me == null) {
                // ---------------- signed out ----------------
                Reveal(0) { SignedOutHero(returning = state.localAccountCount > 0) }
                Spacer(Modifier.height(20.dp))
                if (state.localAccountCount == 0) {
                    Reveal(120) { PerkRow() }
                    Spacer(Modifier.height(24.dp))
                }
                Reveal(220) {
                    Column {
                        Provider.entries.forEachIndexed { i, p ->
                            if (i > 0) Spacer(Modifier.height(10.dp))
                            ProviderButton(p, busy, Accounts.isConfigured(p)) { begin(p, link = false) }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Spacer(Modifier.height(4.dp))
                Text(
                    "Signing in shares only your Google name, email and phone details with Avoenix. Your flows and files are never sent.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp)
                )
                Spacer(Modifier.height(4.dp))
                HelpLink("account", "About accounts")
                LegalConsentLine()
            } else {
                // ---------------- signed in ----------------
                Reveal(0) { ProfileHero(me, uploading = photoBusy, onEditPicture = { photoSheet = true }) }
                Spacer(Modifier.height(14.dp))
                Reveal(100) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        StatTile("Member since", fmtDay(me.createdAt), Icons.Outlined.Schedule, Modifier.weight(1f), onClick = { showMemberSince = true })
                        StatTile(
                            "Sign-in", if (me.linkedProviders.size == 1) "1 method" else "${me.linkedProviders.size} methods",
                            Icons.Outlined.Lock, Modifier.weight(1f)
                        )
                    }
                }

                Reveal(180) {
                    Column {
                        SectionHeader("Profile")
                        Group {
                            ListRow("Display name", me.displayName, Icons.Outlined.Badge, onClick = { draft = me.displayName; editing = true })
                            RowDivider()
                            ListRow("Account ID", me.userId.toString(), Icons.Outlined.Fingerprint,
                                trailing = { Icon(Icons.Outlined.ContentCopy, "Copy", Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                                onClick = { copyToClipboard(ctx, "Avoenix account id", me.userId.toString(), "Account ID copied") })
                        }
                        HelpLink("account", "About your profile")
                    }
                }

                // With a single provider this section only repeats the email pill above and can never be changed
                // (the last sign-in method can't be unlinked), so it appears only once a second provider exists.
                if (Provider.entries.size > 1) Reveal(260) {
                    Column {
                        SectionHeader("Connected accounts")
                        Group {
                            Provider.entries.forEachIndexed { i, p ->
                                if (i > 0) RowDivider()
                                val linked = me.link(p)
                                val canUnlink = me.linkedProviders.size > 1
                                Row(Modifier.fillMaxWidth().heightIn(min = 72.dp).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest),
                                        Alignment.Center
                                    ) { ProviderLogo(p, 24.dp) }
                                    Spacer(Modifier.width(14.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(p.label, style = MaterialTheme.typography.titleMedium)
                                        Text(
                                            if (linked != null) "Connected · ${fmtDay(linked.linkedAt)}" else "Not connected",
                                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    when {
                                        busy == p -> CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                                        linked == null -> FilledTonalButton(
                                            onClick = { begin(p, link = true) }, enabled = busy == null && Accounts.isConfigured(p), shape = MaterialTheme.shapes.small
                                        ) { Text("Link") }
                                        canUnlink -> TextButton(onClick = { confirmUnlink = p }, enabled = busy == null) {
                                            Text("Unlink", color = MaterialTheme.colorScheme.error)
                                        }
                                        else -> Icon(Icons.Outlined.CheckCircle, "Connected", Modifier.size(24.dp), tint = Semantic.ok(mode))
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(24.dp))
                SecondaryButton("Sign out", Modifier.fillMaxWidth(), Icons.AutoMirrored.Outlined.Logout, enabled = busy == null) {
                    confirmSignOut = true
                }
                TextButton(onClick = { confirmServerDelete = true }, enabled = busy == null, modifier = Modifier.fillMaxWidth()) {
                    Text("Remove my record from Avoenix servers", color = MaterialTheme.colorScheme.error)
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (editing) AlertDialog(
        onDismissRequest = { editing = false },
        title = { Text("Display name") },
        text = {
            OutlinedTextField(
                value = draft, onValueChange = { draft = it.take(AccountManager.MAX_NAME) }, singleLine = true,
                supportingText = { Text("${draft.length}/${AccountManager.MAX_NAME}") }
            )
        },
        confirmButton = {
            TextButton(enabled = AccountManager.cleanName(draft) != null, onClick = { editing = false; report(Accounts.updateDisplayName(draft)) }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = { editing = false }) { Text("Cancel") } }
    )

    if (confirmServerDelete) AlertDialog(
        onDismissRequest = { confirmServerDelete = false },
        title = { Text("Remove your record?") },
        text = { Text("This deletes your name, email and install details from the Avoenix server. Your profile on this phone stays. Signing in again adds you back.") },
        confirmButton = {
            TextButton(onClick = { confirmServerDelete = false; accountStepUp("Remove your record from Avoenix servers") { scope.launch { report(Accounts.deleteServerData(ctx)) } } }) {
                Text("Remove", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = { confirmServerDelete = false }) { Text("Cancel") } }
    )

    if (confirmSignOut) AlertDialog(
        onDismissRequest = { confirmSignOut = false },
        icon = { Icon(Icons.AutoMirrored.Outlined.Logout, null) },
        title = { Text("Sign out?") },
        text = { Text("Your profile stays on this phone. Sign back in any time.") },
        confirmButton = {
            TextButton(onClick = { confirmSignOut = false; accountStepUp("Sign out of Avoenix") { scope.launch { report(Accounts.signOut(ctx)) } } }) {
                Text("Sign out", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = { confirmSignOut = false }) { Text("Cancel") } }
    )

    if (showMemberSince && me != null) MemberSinceDialog(me.createdAt) { showMemberSince = false }

    if (photoSheet && me != null) PictureSheet(
        hasCustomPhoto = AvatarRefs.isFile(me.avatar),
        onDismiss = { photoSheet = false },
        onChoose = {
            photoSheet = false
            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        },
        onRemove = { photoSheet = false; scope.launch { report(Accounts.removeAvatar(ctx)) } }
    )

    confirmUnlink?.let { p ->
        AlertDialog(
            onDismissRequest = { confirmUnlink = null },
            title = { Text("Unlink ${p.label}?") },
            text = { Text("You will no longer be able to sign in with ${p.label}. Your profile stays.") },
            confirmButton = { TextButton(onClick = { confirmUnlink = null; report(Accounts.unlink(p)) }) { Text("Unlink", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { confirmUnlink = null }) { Text("Cancel") } }
        )
    }
}

private fun fmtDay(t: Long): String = SimpleDateFormat("MMM d, yyyy", Locale.getDefault()).format(Date(t))

/** Fades and lifts its content in once, a beat after the screen appears. */
@Composable
private fun Reveal(delayMs: Int, content: @Composable () -> Unit) {
    var on by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(delayMs.toLong()); on = true }
    AnimatedVisibility(on, enter = fadeIn(tween(380)) + slideInVertically(tween(380)) { it / 8 }) { content() }
}

/** Avo floating over a soft glow in the accent colour, with the welcome text under it. */
@Composable
private fun SignedOutHero(returning: Boolean) {
    val cs = MaterialTheme.colorScheme
    val bob by rememberInfiniteTransition(label = "hero").animateFloat(
        0f, 1f, infiniteRepeatable(tween(1800, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "bob"
    )
    Column(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(230.dp), Alignment.Center) {
            Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(cs.primary.copy(alpha = 0.32f), Color.Transparent)), CircleShape))
            Image(
                painterResource(R.drawable.avo_mascot), null,
                Modifier.height(168.dp).aspectRatio(425f / 560f).graphicsLayer { translationY = -8.dp.toPx() * bob }
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(if (returning) "Welcome back" else "Make Avoenix yours", style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(
            if (returning) "Sign in with Google to open your profile again."
            else "Optional. Everything works without it.",
            style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 8.dp)
        )
    }
}

@Composable
private fun PerkRow() {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Perk(Icons.Outlined.PhoneAndroid, "On this phone", "Flows and files never leave it", Modifier.weight(1f))
        Perk(Icons.Outlined.Lock, "Optional", "Nothing is locked behind it", Modifier.weight(1f))
        Perk(Icons.Outlined.Bolt, "One tap", "Sign in with Google", Modifier.weight(1f))
    }
}

@Composable
private fun Perk(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, sub: String, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    Surface(modifier, shape = MaterialTheme.shapes.large, color = cs.surfaceContainerLow, border = BorderStroke(1.dp, cs.outline)) {
        Column(Modifier.padding(horizontal = 8.dp, vertical = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(40.dp).background(cs.primary.copy(alpha = 0.14f), CircleShape), Alignment.Center) {
                Icon(icon, null, Modifier.size(22.dp), tint = cs.primary)
            }
            Spacer(Modifier.height(10.dp))
            Text(title, style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center, maxLines = 1)
            Spacer(Modifier.height(2.dp))
            Text(sub, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, textAlign = TextAlign.Center, minLines = 2, maxLines = 2)
        }
    }
}

/**
 * Big profile card: accent-tinted banner, ringed avatar, name, and the email as a pill. Everything sits on one centre
 * line whatever the name length. The only control is the pencil in the top-right corner, and it changes the picture only.
 */
@Composable
private fun ProfileHero(me: LocalAccount, uploading: Boolean, onEditPicture: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val mode = themeMode()
    val shape = RoundedCornerShape(28.dp)
    Box(
        Modifier.fillMaxWidth().clip(shape)
            .background(Brush.verticalGradient(listOf(cs.primary.copy(alpha = 0.30f), cs.surfaceContainerLow, cs.surfaceContainerLow)))
            .border(1.dp, cs.outline, shape)
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                Modifier.size(122.dp).border(3.dp, Brush.sweepGradient(listOf(cs.primary, cs.primary.copy(alpha = 0.25f), cs.primary)), CircleShape).padding(7.dp),
                Alignment.Center
            ) {
                Avatar(me.avatar, 106.dp, pictureUrl = me.pictureUrl, refreshKey = me.updatedAt)
                if (uploading) Box(Modifier.size(106.dp).background(Color.Black.copy(alpha = 0.45f), CircleShape), Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(32.dp), strokeWidth = 3.dp, color = Color.White)
                }
            }
            Spacer(Modifier.height(14.dp))
            Text(
                me.displayName, style = MaterialTheme.typography.headlineMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            val src = me.emailSource
            Row(
                Modifier.clip(CircleShape).background(cs.surfaceContainerHighest).padding(horizontal = 14.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (src != null) { ProviderLogo(src.provider, 16.dp); Spacer(Modifier.width(8.dp)) }
                Text(me.email ?: "No email shared", style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, color = cs.onSurface, modifier = Modifier.weight(1f, fill = false))
                if (me.email != null && me.emailVerified) {
                    Spacer(Modifier.width(6.dp))
                    Icon(Icons.Outlined.Verified, "Verified", Modifier.size(16.dp), tint = Semantic.ok(mode))
                }
            }
            Spacer(Modifier.height(10.dp))
            Text("Local profile on this phone", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, textAlign = TextAlign.Center)
        }
        FilledTonalIconButton(
            onClick = onEditPicture, enabled = !uploading,
            modifier = Modifier.align(Alignment.TopEnd).padding(10.dp).size(40.dp)
        ) { Icon(Icons.Outlined.Edit, "Change profile picture", Modifier.size(20.dp)) }
    }
}

/** What the pencil opens: pick a photo from the gallery, or go back to the default picture. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PictureSheet(hasCustomPhoto: Boolean, onDismiss: () -> Unit, onChoose: () -> Unit, onRemove: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
            Text("Profile picture", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
            Text(
                "Stays on this phone.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp)
            )
            Spacer(Modifier.height(8.dp))
            ListRow("Choose from gallery", "Cropped to a square", Icons.Outlined.PhotoLibrary, onClick = onChoose)
            if (hasCustomPhoto) ListRow("Remove photo", "Go back to the default picture", Icons.Outlined.DeleteOutline, onClick = onRemove)
        }
    }
}

/** Year, date and time the profile was created, each on its own labelled line. */
@Composable
private fun MemberSinceDialog(createdAt: Long, onDismiss: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val d = remember(createdAt) { Date(createdAt) }
    val tz = remember { java.util.TimeZone.getDefault() }
    val year = remember(createdAt) { SimpleDateFormat("yyyy", Locale.getDefault()).format(d) }
    val date = remember(createdAt) { SimpleDateFormat("EEEE, d MMMM", Locale.getDefault()).format(d) }
    val time = remember(createdAt) { SimpleDateFormat("h:mm:ss a", Locale.getDefault()).format(d) }
    val zone = remember(createdAt) { tz.getDisplayName(tz.inDaylightTime(d), java.util.TimeZone.SHORT, Locale.getDefault()) + " (" + SimpleDateFormat("XXX", Locale.getDefault()).format(d) + ")" }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Outlined.Schedule, null) },
        title = { Text("Member since") },
        text = {
            Column {
                Surface(shape = MaterialTheme.shapes.medium, color = cs.surfaceContainerHighest) {
                    Column(Modifier.fillMaxWidth()) {
                        DetailRow("Year", year, Icons.Outlined.CalendarMonth)
                        HorizontalDivider(color = cs.outline)
                        DetailRow("Date", date, Icons.Outlined.Event)
                        HorizontalDivider(color = cs.outline)
                        DetailRow("Time", time, Icons.Outlined.AccessTime)
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text("Times are in $zone.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

@Composable
private fun DetailRow(label: String, value: String, icon: androidx.compose.ui.graphics.vector.ImageVector) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(20.dp), tint = cs.primary)
        Spacer(Modifier.width(12.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, modifier = Modifier.width(52.dp))
        Text(value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
    }
}

/** One line of text that shrinks until it fits, so a date is never cut off. */
@Composable
private fun FitText(text: String, style: androidx.compose.ui.text.TextStyle, modifier: Modifier = Modifier, fontWeight: FontWeight? = null) {
    var scale by remember(text) { mutableFloatStateOf(1f) }
    val base = if (style.fontSize.isSpecified) style.fontSize else 14.sp
    Text(
        text, modifier = modifier, style = style.copy(fontSize = base * scale), fontWeight = fontWeight,
        maxLines = 1, softWrap = false, overflow = TextOverflow.Clip,
        onTextLayout = { if (it.didOverflowWidth && scale > 0.6f) scale *= 0.92f }
    )
}

@Composable
private fun StatTile(
    label: String, value: String, icon: androidx.compose.ui.graphics.vector.ImageVector,
    modifier: Modifier = Modifier, onClick: (() -> Unit)? = null
) {
    val cs = MaterialTheme.colorScheme
    val content: @Composable () -> Unit = {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(34.dp).background(cs.primary.copy(alpha = 0.14f), CircleShape), Alignment.Center) {
                Icon(icon, null, Modifier.size(19.dp), tint = cs.primary)
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                FitText(value, MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            }
            if (onClick != null) Icon(Icons.Outlined.ChevronRight, null, Modifier.size(18.dp), tint = cs.onSurfaceVariant)
        }
    }
    if (onClick != null) Surface(onClick, modifier, shape = MaterialTheme.shapes.large, color = cs.surfaceContainerLow, border = BorderStroke(1.dp, cs.outline)) { content() }
    else Surface(modifier, shape = MaterialTheme.shapes.large, color = cs.surfaceContainerLow, border = BorderStroke(1.dp, cs.outline)) { content() }
}

/** Google's own button look: light in light mode, dark in dark mode, official logo, "Continue with Google". */
@Composable
private fun ProviderButton(p: Provider, busy: Provider?, configured: Boolean, onClick: () -> Unit) {
    val dark = Tokens.of(themeMode()).dark
    val container = if (dark) Color(0xFF131314) else Color.White
    val stroke = if (dark) Color(0xFF8E918F) else Color(0xFF747775)
    val label = if (dark) Color(0xFFE3E3E3) else Color(0xFF1F1F1F)
    val enabled = configured && busy == null
    Surface(
        onClick = onClick, enabled = enabled,
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
        shape = RoundedCornerShape(28.dp), color = container, contentColor = label,
        border = BorderStroke(1.dp, stroke.copy(alpha = if (enabled || busy == p) 1f else 0.4f))
    ) {
        Row(
            Modifier.padding(horizontal = 20.dp).graphicsLayer { alpha = if (enabled || busy == p) 1f else 0.5f },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center
        ) {
            if (busy == p) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = label) else ProviderLogo(p, 22.dp)
            Spacer(Modifier.width(12.dp))
            Text("Continue with ${p.label}", style = MaterialTheme.typography.titleMedium, color = label)
        }
    }
}
