package com.avoenix.app.security

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.avoenix.app.R
import com.avoenix.app.core.Core
import kotlinx.coroutines.delay

/**
 * The screen that covers Avoenix while it is locked. It is opaque and swallows every touch, so nothing underneath can be used
 * or read. It asks for the fingerprint, face or screen lock by itself whenever it appears or the app comes back to the front.
 */
@Composable
fun LockScreen() {
    val ctx = LocalContext.current
    val activity = remember(ctx) { Biometrics.activityOf(ctx) }
    val pausedUntil by AppLock.pausedUntil.collectAsStateWithLifecycle()
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(pausedUntil) {
        while (pausedUntil > System.currentTimeMillis()) { now = System.currentTimeMillis(); delay(500) }
        now = System.currentTimeMillis()
    }
    val wait = LockPolicy.remainingMs(pausedUntil, now)

    fun unlock() {
        val a = activity ?: return
        if (busy || LockPolicy.remainingMs(Core.store.lockedUntil, System.currentTimeMillis()) > 0L) return
        busy = true
        AppLock.authenticate(a, "Unlock Avoenix", null, unlockApp = true) { busy = false }
    }

    // ask when the screen appears and again every time the app comes back to the front while it is still locked
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) unlock() }
        owner.lifecycle.addObserver(o)
        onDispose { owner.lifecycle.removeObserver(o) }
    }

    BackHandler { activity?.moveTaskToBack(true) }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background, contentColor = MaterialTheme.colorScheme.onBackground) {
    Column(
        Modifier.fillMaxSize()
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
    ) {
        Image(painterResource(R.drawable.ic_logo_color), null, Modifier.size(72.dp))
        Spacer(Modifier.height(20.dp))
        Text("Avoenix is locked", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onBackground, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(
            if (wait > 0L) "Too many wrong tries. You can try again in ${LockPolicy.describeWait(wait)}."
            else "Use your fingerprint, face or screen lock to open it.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(24.dp))
        Button(onClick = { unlock() }, enabled = wait == 0L && !busy) { Text("Unlock") }
    }
    }
}
