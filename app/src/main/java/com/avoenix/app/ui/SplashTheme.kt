package com.avoenix.app.ui

import android.app.Activity
import android.os.Build
import com.avoenix.app.R
import com.avoenix.app.core.ThemeMode

/**
 * Keeps the launch splash (the Avoenix logo on the app's own background) in step with the theme chosen inside the app.
 *
 * Android 13+ remembers a splash theme for the next launch, so Light, Dark and AMOLED Black each get their own background. The logo is full colour (yellow to red) and the same on all of them.
 * Android 12 and older cannot change the splash at run time: there it follows the device's dark mode (Theme.Avoenix.Starting).
 */
object SplashTheme {
    fun sync(activity: Activity, mode: ThemeMode) {
        if (Build.VERSION.SDK_INT < 33) return
        val style = when (mode) {
            ThemeMode.LIGHT -> R.style.Theme_Avoenix_Starting_Light
            ThemeMode.DARK -> R.style.Theme_Avoenix_Starting_Dark
            ThemeMode.AMOLED -> R.style.Theme_Avoenix_Starting_Amoled
            ThemeMode.SYSTEM -> R.style.Theme_Avoenix_Starting
        }
        runCatching { activity.splashScreen.setSplashScreenTheme(style) }
    }
}
