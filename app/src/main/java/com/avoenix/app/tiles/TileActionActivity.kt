package com.avoenix.app.tiles

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import com.avoenix.app.capture.CaptureService
import com.avoenix.app.core.Core
import com.avoenix.app.overlay.OverlayService
import com.avoenix.app.ui.MainActivity

/**
 * Invisible stop-over for Quick Settings tiles. Launching it from a tile closes the notification shade, and an
 * activity that is on screen may start foreground services, which a tile on its own may not. It does its one job
 * and finishes at once, without any animation.
 */
class TileActionActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Core.init(this)
        when (intent?.getStringExtra(EXTRA_DO)) {
            DO_SHOT -> CaptureService.send(this, CaptureService.ACTION_SHOT, SHADE_MS)
            DO_RECORD -> CaptureService.send(this, CaptureService.ACTION_REC_START, SHADE_MS)
            DO_OVERLAY_ON -> OverlayService.turnOn(this)
            DO_OPEN -> startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        finish()
        @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }

    companion object {
        const val EXTRA_DO = "do"
        const val DO_SHOT = "shot"
        const val DO_RECORD = "record"
        const val DO_OVERLAY_ON = "overlay_on"
        const val DO_OPEN = "open"
        /** Time the shade needs to slide away, so it is not in the picture. */
        private const val SHADE_MS = 450L

        fun intent(ctx: Context, what: String) = Intent(ctx, TileActionActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_NO_HISTORY or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
            .putExtra(EXTRA_DO, what)
    }
}
