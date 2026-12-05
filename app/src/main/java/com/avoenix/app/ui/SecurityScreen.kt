package com.avoenix.app.ui

import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.avoenix.app.core.Core
import com.avoenix.app.security.*

/** Settings > Security and lock: the app lock, what asks again, encryption on this device and the emergency stop. */
@Composable
fun SecurityScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val activity = remember(ctx) { Biometrics.activityOf(ctx) }
    val store = Core.store
    var lockOn by remember { mutableStateOf(store.appLockEnabled) }
    var delaySec by remember { mutableStateOf(store.autoLockSeconds) }
    var secure by remember { mutableStateOf(store.secureWindow) }
    var entry by remember { mutableStateOf(store.guardEntryPoints) }
    var vault by remember { mutableStateOf(store.encryptAtRest) }
    var shake by remember { mutableStateOf(store.stopOnShake) }
    var volume by remember { mutableStateOf(store.stopOnVolumeKeys) }
    val stepUps = remember { mutableStateMapOf<String, Boolean>().apply { StepUp.ALL.forEach { (k, _) -> put(k, store.stepUpOn(k)) } } }
    val status = remember { Biometrics.status(ctx) }
    val vaultOk = remember { Vault.available() }

    fun setLock(on: Boolean) {
        val a = activity ?: return
        if (on && status == DeviceAuth.NONE) {
            Toast.makeText(ctx, "Set a screen lock (PIN, pattern, password) or a fingerprint in Android settings first.", Toast.LENGTH_LONG).show(); return
        }
        AppLock.authenticate(a, if (on) "Turn on the Avoenix lock" else "Turn off the Avoenix lock", if (on) "Check that it works" else null) { ok ->
            if (ok) { store.appLockEnabled = on; lockOn = on; AppLock.refreshFlags() }
        }
    }

    Column(Modifier.fillMaxSize()) {
        AvTopBar("Security and lock", onBack)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            Spacer(Modifier.height(8.dp))
            SectionHeader("Avoenix lock")
            Group {
                SwitchRow("Lock Avoenix", "Ask for your fingerprint, face or screen lock to open the app", lockOn) { setLock(it) }
                RowDivider()
                ListRow("What this phone can check", status.label, Icons.Outlined.Fingerprint)
                if (lockOn) {
                    RowDivider()
                    ListRow("Lock now", "Covers the app straight away", Icons.Outlined.Lock, onClick = { AppLock.lockNow() })
                }
            }
            HelpLink("lock", "What the lock covers")

            if (lockOn) {
                SectionHeader("Lock again")
                Group {
                    AutoLock.entries.forEachIndexed { i, a ->
                        if (i > 0) RowDivider()
                        ListRow(a.label, onClick = { delaySec = a.seconds; store.autoLockSeconds = a.seconds },
                            trailing = { RadioButton(selected = delaySec == a.seconds, onClick = { delaySec = a.seconds; store.autoLockSeconds = a.seconds }) })
                    }
                }
                Caption("\"Immediately\" also locks when you pick a file.")

                SectionHeader("Privacy")
                Group {
                    SwitchRow("Hide Avoenix in Recents and block screenshots", "The app's picture in the app switcher is blank", secure) { secure = it; store.secureWindow = it; AppLock.refreshFlags() }
                    RowDivider()
                    SwitchRow("Guard the overlay, tiles, widgets and shortcuts", "They ask first when starting a capture or a flow, for as long as the lock time", entry) { entry = it; store.guardEntryPoints = it }
                }

                SectionHeader("Ask again before")
                Group {
                    StepUp.ALL.forEachIndexed { i, (key, label) ->
                        if (i > 0) RowDivider()
                        SwitchRow(label, checked = stepUps[key] == true) { stepUps[key] = it; store.setStepUp(key, it) }
                    }
                }
                Caption("One check covers a second action within 30 seconds.")
            }

            SectionHeader("Encryption on this device")
            Group {
                SwitchRow(
                    "Encrypt flows, schedules, rules and history",
                    if (vaultOk) "Locked with a key that stays in the Android Keystore" else "This phone's Keystore could not be used, so data stays readable in private storage",
                    vault && vaultOk, enabled = vaultOk
                ) { vault = it; store.encryptAtRest = it }
            }
            HelpLink("lock", "About encryption on this device")

            SectionHeader("Emergency stop")
            Group {
                SwitchRow("Shake the phone", "Stops a running flow. The motion sensor is only listened to while a flow runs", shake) { shake = it; store.stopOnShake = it }
                RowDivider()
                SwitchRow("Press both volume keys", "Stops a running flow (needs the Accessibility Engine on)", volume) { volume = it; store.stopOnVolumeKeys = it }
            }

            SectionHeader("Android")
            Group {
                ListRow("Android security settings", "Screen lock, fingerprint and face", Icons.Outlined.Shield, onClick = {
                    ctx.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                })
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
