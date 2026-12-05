package com.avoenix.app.automation

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import com.avoenix.app.core.Core
import com.avoenix.app.core.CoreEvent
import com.avoenix.app.core.ShakeDetector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Stops a running flow when the phone is shaken firmly (the volume-keys version lives in the accessibility service).
 * The motion sensor is listened to only while a flow is actually running, so it costs nothing the rest of the time,
 * and the readings are never stored: each one is compared with a threshold and dropped.
 */
object EmergencyGestures {
    private var started = false
    private var listener: SensorEventListener? = null

    fun start(ctx: Context) {
        if (started) return
        started = true
        val app = ctx.applicationContext
        val sm = app.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return
        val accel = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
            Core.activeWorkflowId.collect { running ->
                listener?.let { sm.unregisterListener(it) }
                listener = null
                if (running != null && Core.store.stopOnShake) {
                    val detector = ShakeDetector()
                    val l = object : SensorEventListener {
                        override fun onSensorChanged(e: SensorEvent) {
                            if (detector.onSample(e.values[0], e.values[1], e.values[2], SystemClock.elapsedRealtime())) {
                                Core.log(com.avoenix.app.core.Engine.AUTOMATION, "Shake detected: stopping the flow", com.avoenix.app.core.Severity.WARNING)
                                Core.emit(CoreEvent.EmergencyStop)
                            }
                        }
                        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
                    }
                    listener = l
                    sm.registerListener(l, accel, SensorManager.SENSOR_DELAY_GAME)
                }
            }
        }
    }
}
