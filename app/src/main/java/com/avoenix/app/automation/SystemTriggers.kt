package com.avoenix.app.automation

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Bundle
import android.os.Looper
import androidx.core.content.ContextCompat
import com.avoenix.app.core.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Triggers that come from the phone itself: the charger, Wi-Fi, Bluetooth and places.
 * This object only notices them and publishes a [CoreEvent.SystemEvent]; the Automation Engine decides which flows to run,
 * with the same checks as for any trigger (the engine must be on, the flow switched on, run limits, one flow at a time).
 * Nothing is read from the connection beyond "it connected" or "it disconnected": no network names, no device names, no addresses.
 * A place is compared with the phone's location on the phone and is never sent anywhere.
 */
object SystemTriggers {
    private var started = false
    private lateinit var app: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private var wifiUp = false
    private var lastBt = 0L

    private val tracker = PlaceTracker()
    private var locationListener: LocationListener? = null

    fun start(ctx: Context) {
        if (started) return
        started = true
        app = ctx.applicationContext

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED); addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED); addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
        }
        ContextCompat.registerReceiver(app, object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                when (i.action) {
                    Intent.ACTION_POWER_CONNECTED -> emit(TriggerType.CHARGING_STARTED)
                    Intent.ACTION_POWER_DISCONNECTED -> emit(TriggerType.CHARGING_STOPPED)
                    BluetoothDevice.ACTION_ACL_CONNECTED -> bluetooth(TriggerType.BLUETOOTH_CONNECTED)
                    BluetoothDevice.ACTION_ACL_DISCONNECTED -> bluetooth(TriggerType.BLUETOOTH_DISCONNECTED)
                }
            }
        }, filter, ContextCompat.RECEIVER_NOT_EXPORTED)

        runCatching {
            val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            cm.registerNetworkCallback(
                NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(),
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) { if (!wifiUp) { wifiUp = true; emit(TriggerType.WIFI_CONNECTED) } }
                    override fun onLost(network: Network) { if (wifiUp) { wifiUp = false; emit(TriggerType.WIFI_DISCONNECTED) } }
                }
            )
        }

        // places: listen for location only while at least one switched-on flow uses one
        scope.launch { Core.workflows.collect { syncLocation(it) } }
    }

    private fun emit(t: TriggerType, detail: String = "") = Core.emit(CoreEvent.SystemEvent(t, detail))

    /** Several Bluetooth links often connect at once (watch, earbuds); one event per few seconds is enough. */
    private fun bluetooth(t: TriggerType) {
        val now = System.currentTimeMillis()
        if (now - lastBt < 4000L) return
        lastBt = now
        emit(t)
    }

    // ------------------------------------------------------------------ places

    fun hasLocationPermission(ctx: Context) =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun placeFlows(flows: List<Workflow>) = flows.filter {
        it.enabled && (it.trigger == TriggerType.LOCATION_ARRIVE || it.trigger == TriggerType.LOCATION_LEAVE) && Place.parse(flowPlace(it)) != null
    }

    /** The place of a flow: from the visual definition's trigger node when there is one, otherwise from the flow itself. */
    fun flowPlace(w: Workflow): String = w.graph?.trigger()?.value?.takeIf { it.isNotBlank() } ?: w.triggerValue

    @SuppressLint("MissingPermission")
    private fun syncLocation(flows: List<Workflow>) {
        val wanted = placeFlows(flows)
        tracker.forgetExcept(wanted.map { it.id }.toSet())
        if (wanted.isEmpty() || !hasLocationPermission(app) || !Core.store.engineEnabled(Engine.AUTOMATION)) { stopLocation(); return }
        if (locationListener != null) return
        val lm = app.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        val l = object : LocationListener {
            override fun onLocationChanged(loc: Location) = onFix(loc)
            @Deprecated("Deprecated in Java") override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}
        }
        locationListener = l
        runCatching {
            if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 60_000L, 50f, l, Looper.getMainLooper())
            lm.requestLocationUpdates(LocationManager.PASSIVE_PROVIDER, 60_000L, 50f, l, Looper.getMainLooper())
        }.onFailure { Core.log(Engine.AUTOMATION, "Could not listen for the phone's location", Severity.WARNING) }
    }

    private fun stopLocation() {
        val l = locationListener ?: return
        locationListener = null
        runCatching { (app.getSystemService(Context.LOCATION_SERVICE) as LocationManager).removeUpdates(l) }
    }

    private fun onFix(loc: Location) {
        for (w in placeFlows(Core.workflows.value)) {
            val place = Place.parse(flowPlace(w)) ?: continue
            val move = tracker.update(w.id, place, loc.latitude, loc.longitude) ?: continue
            if (move == PlaceTracker.Move.ARRIVED && w.trigger == TriggerType.LOCATION_ARRIVE) emit(TriggerType.LOCATION_ARRIVE, w.id)
            if (move == PlaceTracker.Move.LEFT && w.trigger == TriggerType.LOCATION_LEAVE) emit(TriggerType.LOCATION_LEAVE, w.id)
        }
    }

    /** One fix for the "Use my current location" button. Null when no location is known yet. */
    @SuppressLint("MissingPermission")
    fun lastKnown(ctx: Context): Location? {
        if (!hasLocationPermission(ctx)) return null
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        return listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
            .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }
    }
}
