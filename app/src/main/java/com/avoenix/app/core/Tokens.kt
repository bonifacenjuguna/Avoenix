package com.avoenix.app.core

/** Single source of truth for colours, shared by the Compose UI and the overlay windows. */
object Tokens {
    class Set(
        val dark: Boolean,
        val bg: Int, val surface: Int, val raised: Int, val raisedHigh: Int, val stroke: Int,
        val text: Int, val muted: Int, val accent: Int, val onAccent: Int,
        val danger: Int, val ok: Int, val warn: Int
    )

    /** Pure black for OLED screens. */
    val AMOLED = Set(
        dark = true,
        bg = 0xFF000000.toInt(), surface = 0xFF0B0B0D.toInt(), raised = 0xFF16161A.toInt(),
        raisedHigh = 0xFF1F1F24.toInt(), stroke = 0xFF2A2A30.toInt(),
        text = 0xFFF2F2F5.toInt(), muted = 0xFF9A9AA6.toInt(),
        accent = 0xFF8AB4F8.toInt(), onAccent = 0xFF0A1A33.toInt(),
        danger = 0xFFFF6B6B.toInt(), ok = 0xFF4CD08A.toInt(), warn = 0xFFFFC857.toInt()
    )

    /** The modern Android dark look: soft blue-grey surfaces instead of black. */
    val DARK = Set(
        dark = true,
        bg = 0xFF111418.toInt(), surface = 0xFF191C20.toInt(), raised = 0xFF1D2024.toInt(),
        raisedHigh = 0xFF272A2F.toInt(), stroke = 0xFF3A3E45.toInt(),
        text = 0xFFE1E2E8.toInt(), muted = 0xFFA9ADB7.toInt(),
        accent = 0xFFA8C8FF.toInt(), onAccent = 0xFF003062.toInt(),
        danger = 0xFFFFB4AB.toInt(), ok = 0xFF6DD58C.toInt(), warn = 0xFFF0C36A.toInt()
    )

    val LIGHT = Set(
        dark = false,
        bg = 0xFFF6F7F9.toInt(), surface = 0xFFFFFFFF.toInt(), raised = 0xFFF0F2F5.toInt(),
        raisedHigh = 0xFFE6E9EE.toInt(), stroke = 0xFFD5D9E0.toInt(),
        text = 0xFF14161B.toInt(), muted = 0xFF5B606B.toInt(),
        accent = 0xFF1F5FD6.toInt(), onAccent = 0xFFFFFFFF.toInt(),
        danger = 0xFFC62828.toInt(), ok = 0xFF1B7F46.toInt(), warn = 0xFF9A6700.toInt()
    )

    /** "Device default" becomes Dark or Light depending on the phone's current setting. */
    fun resolve(mode: ThemeMode): ThemeMode =
        if (mode == ThemeMode.SYSTEM) (if (Core.systemDark.value) ThemeMode.DARK else ThemeMode.LIGHT) else mode

    fun of(mode: ThemeMode): Set = when (resolve(mode)) {
        ThemeMode.AMOLED -> AMOLED
        ThemeMode.DARK -> DARK
        else -> LIGHT
    }

    fun overlay(mode: OverlayThemeMode, app: ThemeMode): Set = when (mode) {
        OverlayThemeMode.FOLLOW -> of(app)
        OverlayThemeMode.SYSTEM -> of(ThemeMode.SYSTEM)
        OverlayThemeMode.DARK -> DARK
        OverlayThemeMode.AMOLED -> AMOLED
        OverlayThemeMode.LIGHT -> LIGHT
    }
}
