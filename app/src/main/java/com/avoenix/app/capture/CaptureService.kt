package com.avoenix.app.capture

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.view.WindowManager
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.avoenix.app.R
import com.avoenix.app.core.*
import com.avoenix.app.storage.MediaRepository
import com.avoenix.app.storage.RecordingTarget
import com.avoenix.app.ui.MainActivity
import kotlinx.coroutines.*

/**
 * Capture Engine. One MediaProjection + one VirtualDisplay per session (required on Android 14+).
 * The display surface is switched between an ImageReader (screenshots) and a MediaRecorder (video).
 * Output goes straight to shared storage through [MediaRepository]. An idle session ends by itself.
 */
class CaptureService : Service() {

    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var repo: MediaRepository
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var recorder: MediaRecorder? = null
    private var target: RecordingTarget? = null
    private var timerJob: Job? = null
    private var pendingShot = false
    private var width = 0
    private var height = 0
    private var dpi = 0
    private var dpiFlip = false
    private var recW = 0
    private var recH = 0
    private var returnToRecorder = false
    /** True while the foreground service is also declared as a microphone user. Without that Android 11+ feeds a background app silence. */
    private var micForeground = false
    private val idleRunnable = Runnable {
        if (!Core.recording.value) {
            Core.log(Engine.CAPTURE, "Capture session ended after being idle")
            releaseAll(); stopSelf()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Core.init(this)
        repo = MediaRepository(this)
        scope.launch(Dispatchers.IO) { repo.cleanupIncomplete() }
        scope.launch {
            Core.events.collect { if (it is CoreEvent.RequestScreenshot) takeScreenshot() }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // A service started with startForegroundService must call startForeground quickly.
        if (!Core.projectionReady.value && intent?.action != ACTION_INIT) startFg("Waiting for capture permission")
        when (intent?.action) {
            ACTION_INIT -> initProjection(intent)
            ACTION_SHOT -> later(intent) { takeScreenshot() }
            ACTION_REC_START -> later(intent) { startRecording() }
            ACTION_REC_STOP -> stopRecording()
            ACTION_REC_PAUSE -> pauseRecording()
            ACTION_REC_RESUME -> resumeRecording()
            ACTION_RELEASE -> { releaseAll(); stopSelf() }
            else -> if (!Core.projectionReady.value) stopSelf()
        }
        return START_NOT_STICKY
    }

    /** Runs [block] now, or after EXTRA_DELAY ms (a Quick Settings tile waits for the notification shade to finish closing). */
    private fun later(intent: Intent?, block: () -> Unit) {
        val d = intent?.getLongExtra(EXTRA_DELAY, 0L) ?: 0L
        // Without permission yet the consent screen must open right now: Android does not let a background app open one later.
        if (d > 0 && Core.projectionReady.value) main.postDelayed(block, d) else block()
    }

    // ------------------------------------------------------------ setup

    private fun initProjection(intent: Intent) {
        startFg("Screen capture ready")
        @Suppress("DEPRECATION")
        val data = intent.getParcelableExtra<Intent>(EXTRA_DATA)
        val code = intent.getIntExtra(EXTRA_CODE, 0)
        if (data == null) { fail("Missing permission data"); return }
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        try {
            projection = mpm.getMediaProjection(code, data)
            projection?.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    main.post { Core.log(Engine.CAPTURE, "Screen capture session ended by the system", Severity.WARNING); releaseAll(); stopSelf() }
                }
            }, main)
            setupDisplay()
            Core.projectionReady.value = true
            Core.log(Engine.CAPTURE, "Screen capture authorized")
            when (intent.getStringExtra(EXTRA_THEN)) {
                "shot" -> takeScreenshot()
                "rec" -> startRecording()
                else -> scheduleIdle()
            }
        } catch (e: Exception) {
            fail("Could not start projection: ${e.message}")
        }
    }

    private fun setupDisplay() {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(dm)
        width = dm.widthPixels; height = dm.heightPixels; dpi = dm.densityDpi
        reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2).also { r ->
            r.setOnImageAvailableListener({ rd ->
                val img = try { rd.acquireLatestImage() } catch (e: Exception) { null } ?: return@setOnImageAvailableListener
                try {
                    if (pendingShot) {
                        pendingShot = false
                        val plane = img.planes[0]
                        val rowPad = plane.rowStride - plane.pixelStride * width
                        val bmp = Bitmap.createBitmap(width + rowPad / plane.pixelStride, height, Bitmap.Config.ARGB_8888)
                        bmp.copyPixelsFromBuffer(plane.buffer)
                        val out = Bitmap.createBitmap(bmp, 0, 0, width, height)
                        bmp.recycle()
                        // The frame is copied; show the screen again immediately, then encode off the main thread.
                        backToRecorder()
                        Core.emit(CoreEvent.OverlayRestoreAfterCapture)
                        saveShot(out)
                    }
                } finally { img.close() }
            }, main)
        }
        display = projection?.createVirtualDisplay(
            "avoenix-capture", width, height, dpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader!!.surface, null, main
        )
    }

    // ------------------------------------------------------------ screenshots

    private fun takeScreenshot() {
        if (!Core.store.engineEnabled(Engine.CAPTURE)) { Core.log(Engine.CAPTURE, "Screenshot blocked: Capture Engine disabled", Severity.WARNING); return }
        if (!Core.projectionReady.value) { requestProjection("shot"); return }
        main.removeCallbacks(idleRunnable)
        if (Core.recording.value) { shotWhileRecording(); return }
        // Overlay exclusion: hide our own windows, wait for a redraw, capture, restore.
        Core.emit(CoreEvent.OverlayHideForCapture)
        main.postDelayed({
            pendingShot = true
            dpiFlip = !dpiFlip
            runCatching { display?.resize(width, height, if (dpiFlip) dpi + 1 else dpi) }   // forces a fresh frame
        }, 250)
        main.postDelayed({
            if (pendingShot) {
                pendingShot = false
                Core.emit(CoreEvent.OverlayRestoreAfterCapture)
                Core.log(Engine.CAPTURE, "Screenshot timed out (no frame received)", Severity.ERROR)
                scheduleIdle()
            }
        }, 2500)
    }

    /**
     * One virtual display can feed only one surface at a time, so for a screenshot during a recording it is pointed at
     * the screenshot reader for the moment it takes to grab a frame, then straight back at the recorder. The video
     * simply holds its last picture for that moment (a fraction of a second).
     */
    private fun shotWhileRecording() {
        val d = display ?: return
        if (Core.recordingPaused.value) { Core.log(Engine.CAPTURE, "Screenshot skipped: recording is paused", Severity.WARNING); return }
        if (Core.store.overlayWhileRecording) Core.emit(CoreEvent.OverlayHideForCapture)   // otherwise the orb is already out of the picture
        main.postDelayed({
            if (!Core.recording.value) return@postDelayed
            pendingShot = true
            returnToRecorder = true
            dpiFlip = !dpiFlip
            runCatching {
                d.surface = reader?.surface
                d.resize(width, height, if (dpiFlip) dpi + 1 else dpi)
            }.onFailure { backToRecorder(); pendingShot = false }
        }, if (Core.store.overlayWhileRecording) 250L else 0L)
        main.postDelayed({
            if (pendingShot) {
                pendingShot = false
                backToRecorder()
                Core.emit(CoreEvent.OverlayRestoreAfterCapture)
                Core.log(Engine.CAPTURE, "Screenshot timed out (no frame received)", Severity.ERROR)
            }
        }, 2500)
    }

    /** Gives the display back to the recorder after a screenshot taken during a recording. */
    private fun backToRecorder() {
        if (!returnToRecorder) return
        returnToRecorder = false
        val r = recorder ?: return
        runCatching { display?.resize(recW, recH, dpi); display?.surface = r.surface }
    }

    private fun saveShot(bmp: Bitmap) {
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { repo.saveScreenshot(bmp) } }
            bmp.recycle()
            result.onSuccess {
                Core.log(Engine.CAPTURE, "Screenshot saved to Pictures/${MediaRepository.APP_DIR}")
                Core.emit(CoreEvent.ScreenshotSaved(it.toString()))
                Toast.makeText(this@CaptureService, "Screenshot saved to Pictures/${MediaRepository.APP_DIR}", Toast.LENGTH_SHORT).show()
            }.onFailure {
                Core.log(Engine.CAPTURE, "Screenshot failed: ${it.message}", Severity.ERROR)
                Core.emit(CoreEvent.ScreenshotSaved(null))
                Toast.makeText(this@CaptureService, "Screenshot failed: ${it.message}", Toast.LENGTH_LONG).show()
            }
            scheduleIdle()
        }
    }

    // ------------------------------------------------------------ recording

    private fun startRecording() {
        if (!Core.store.engineEnabled(Engine.CAPTURE)) { Core.log(Engine.CAPTURE, "Recording blocked: Capture Engine disabled", Severity.WARNING); return }
        if (!Core.projectionReady.value) { requestProjection("rec"); return }
        if (Core.recording.value) return
        main.removeCallbacks(idleRunnable)
        val store = Core.store
        val useAudio = store.recordAudio &&
            ContextCompat.checkSelfPermission(this, android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (store.recordAudio && !useAudio) {
            Core.log(Engine.CAPTURE, "Microphone permission missing; recording without audio", Severity.WARNING)
            Toast.makeText(this, "Recording without sound: microphone permission is not granted", Toast.LENGTH_LONG).show()
        }
        // Tell Android this service uses the microphone BEFORE the recorder opens it; otherwise the audio track comes out silent.
        micForeground = useAudio
        var micOk = useAudio
        if (useAudio) {
            micOk = runCatching { startFg("Starting recording", recording = true) }.isSuccess
            if (!micOk) {
                micForeground = false
                runCatching { startFg("Starting recording", recording = true) }
                Core.log(Engine.CAPTURE, "Android refused microphone use for this service; recording without audio", Severity.WARNING)
                Toast.makeText(this, "Recording without sound: Android blocked microphone access", Toast.LENGTH_LONG).show()
            }
        }
        val withAudio = useAudio && micOk
        var t: RecordingTarget? = null
        try {
            val scale = store.recordScalePercent.coerceIn(25, 100) / 100f
            val w = ((width * scale).toInt() / 2) * 2
            val h = ((height * scale).toInt() / 2) * 2
            t = repo.beginRecording()
            target = t
            @Suppress("DEPRECATION")
            val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else MediaRecorder()
            if (withAudio) r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            if (withAudio) {
                r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                r.setAudioChannels(1)
                r.setAudioSamplingRate(44_100)
                r.setAudioEncodingBitRate(128_000)
            }
            r.setVideoSize(w, h)
            r.setVideoFrameRate(store.recordFps)
            r.setVideoEncodingBitRate(store.recordBitrateMbps * 1_000_000)
            if (t.pfd != null) r.setOutputFile(t.pfd.fileDescriptor) else r.setOutputFile(t.file!!.absolutePath)
            r.prepare()
            recorder = r
            recW = w; recH = h
            display?.resize(w, h, dpi)
            display?.surface = r.surface
            r.start()
            Core.recording.value = true
            Core.recordingPaused.value = false
            Core.recordingSeconds.value = 0
            startFg("Recording", recording = true)
            timerJob?.cancel()
            timerJob = scope.launch {
                while (isActive) {
                    delay(1000)
                    if (!Core.recordingPaused.value) {
                        Core.recordingSeconds.value += 1
                        startFg("Recording ${fmt(Core.recordingSeconds.value)}", recording = true)
                    }
                }
            }
            if (!store.overlayWhileRecording) {
                Core.emit(CoreEvent.OverlayHideForCapture) // overlay windows would be captured; they stay hidden, the notification has Stop
                Core.log(Engine.CAPTURE, "Recording started (overlay hidden; use the notification to pause or stop)")
            } else Core.log(Engine.CAPTURE, "Recording started (overlay kept visible, so it is in the video)")
        } catch (e: Exception) {
            Core.log(Engine.CAPTURE, "Recording failed to start: ${e.message}", Severity.ERROR)
            micForeground = false
            cleanupRecorder()
            t?.let { repo.cancelRecording(it) }
            target = null
            Core.emit(CoreEvent.OverlayRestoreAfterCapture)
            scheduleIdle()
        }
    }

    private fun pauseRecording() {
        if (!Core.recording.value || Core.recordingPaused.value) return
        runCatching { recorder?.pause(); Core.recordingPaused.value = true; startFg("Recording paused", recording = true) }
    }

    private fun resumeRecording() {
        if (!Core.recording.value || !Core.recordingPaused.value) return
        runCatching { recorder?.resume(); Core.recordingPaused.value = false }
    }

    private fun stopRecording() {
        if (!Core.recording.value) return
        val t = target
        val secs = Core.recordingSeconds.value
        var ok = true
        try { recorder?.stop() } catch (e: Exception) {
            ok = false
            Core.log(Engine.CAPTURE, "Recording ended with an error and was discarded: ${e.message}", Severity.ERROR)
        }
        cleanupRecorder()
        target = null
        if (t != null) {
            if (ok) {
                scope.launch {
                    val uri = withContext(Dispatchers.IO) { runCatching { repo.finishRecording(t) }.getOrNull() }
                    if (uri != null) {
                        Core.log(Engine.CAPTURE, "Recording saved to Movies/${MediaRepository.APP_DIR} (${secs}s)")
                        Toast.makeText(this@CaptureService, "Recording saved to Movies/${MediaRepository.APP_DIR}", Toast.LENGTH_SHORT).show()
                    } else {
                        withContext(Dispatchers.IO) { repo.cancelRecording(t) }
                        Core.log(Engine.CAPTURE, "Recording could not be saved", Severity.ERROR)
                    }
                }
            } else repo.cancelRecording(t)
        }
        Core.recordingSeconds.value = 0
        Core.emit(CoreEvent.OverlayRestoreAfterCapture)
        startFg("Screen capture ready")
        scheduleIdle()
    }

    private fun cleanupRecorder() {
        timerJob?.cancel()
        returnToRecorder = false
        runCatching { display?.surface = reader?.surface }
        runCatching { display?.resize(width, height, dpi) }
        runCatching { recorder?.reset(); recorder?.release() }
        recorder = null
        micForeground = false
        Core.recording.value = false
        Core.recordingPaused.value = false
    }

    // ------------------------------------------------------------ plumbing

    private fun scheduleIdle() {
        main.removeCallbacks(idleRunnable)
        main.postDelayed(idleRunnable, IDLE_MS)
    }

    private fun requestProjection(then: String) {
        startActivity(Intent(this, ProjectionRequestActivity::class.java).apply {
            // Own task (see manifest taskAffinity) so Avoenix itself is never brought to the front.
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_NO_HISTORY or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
            putExtra(EXTRA_THEN, then)
        })
    }

    private fun fail(msg: String) {
        Core.log(Engine.CAPTURE, msg, Severity.ERROR)
        releaseAll(); stopSelf()
    }

    private fun releaseAll() {
        main.removeCallbacks(idleRunnable)
        if (Core.recording.value) stopRecording()
        runCatching { display?.release() }
        runCatching { reader?.close() }
        runCatching { projection?.stop() }
        display = null; reader = null; projection = null
        Core.projectionReady.value = false
        Core.emit(CoreEvent.OverlayRestoreAfterCapture)
    }

    override fun onDestroy() {
        main.removeCallbacks(idleRunnable)
        releaseAll()
        scope.cancel()
        super.onDestroy()
    }

    private fun startFg(text: String, recording: Boolean = false) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.notif_channel_capture), NotificationManager.IMPORTANCE_LOW))
        val b = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_logo)
            .setContentTitle("Avoenix capture")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        if (recording) {
            b.addAction(0, "Stop", pi(ACTION_REC_STOP))
            if (Core.recordingPaused.value) b.addAction(0, "Resume", pi(ACTION_REC_RESUME))
            else b.addAction(0, "Pause", pi(ACTION_REC_PAUSE))
        } else if (Core.projectionReady.value) {
            b.addAction(0, "End session", pi(ACTION_RELEASE))
        }
        val n: Notification = b.build()
        if (Build.VERSION.SDK_INT >= 29) {
            var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            if (micForeground && Build.VERSION.SDK_INT >= 30) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            startForeground(NOTIF_ID, n, type)
        } else startForeground(NOTIF_ID, n)
    }

    private fun pi(action: String): PendingIntent = PendingIntent.getService(
        this, action.hashCode(), Intent(this, CaptureService::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun fmt(s: Int) = "%02d:%02d".format(s / 60, s % 60)

    companion object {
        const val ACTION_INIT = "avoenix.capture.INIT"
        const val ACTION_SHOT = "avoenix.capture.SHOT"
        const val ACTION_REC_START = "avoenix.capture.REC_START"
        const val ACTION_REC_STOP = "avoenix.capture.REC_STOP"
        const val ACTION_REC_PAUSE = "avoenix.capture.REC_PAUSE"
        const val ACTION_REC_RESUME = "avoenix.capture.REC_RESUME"
        const val ACTION_RELEASE = "avoenix.capture.RELEASE"
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"
        const val EXTRA_THEN = "then"
        const val EXTRA_DELAY = "delay"
        private const val CHANNEL = "avoenix_capture"
        private const val NOTIF_ID = 4202
        private const val IDLE_MS = 120_000L

        fun send(context: Context, action: String, delayMs: Long = 0L) {
            if (action == ACTION_RELEASE && !Core.projectionReady.value) return
            context.startForegroundService(Intent(context, CaptureService::class.java).setAction(action).putExtra(EXTRA_DELAY, delayMs))
        }

        /** For a service that is already running (stop, pause): no foreground start, so it is allowed from the background. */
        fun sendToRunning(context: Context, action: String) {
            runCatching { context.startService(Intent(context, CaptureService::class.java).setAction(action)) }
        }
    }
}
