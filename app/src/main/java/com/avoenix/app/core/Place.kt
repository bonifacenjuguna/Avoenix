package com.avoenix.app.core

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A place on the map used by the "I arrive at / leave a place" triggers. Stored in the trigger's value as "lat,lng,radius|name".
 * The place lives only in the flow on this phone. It is checked against the phone's location on the phone and never sent anywhere.
 * Pure Kotlin, unit-tested.
 */
data class Place(val lat: Double, val lng: Double, val radiusM: Int, val name: String) {
    fun encode(): String = "%.5f,%.5f,%d|%s".format(java.util.Locale.US, lat, lng, radiusM, name.replace("|", " ").take(40))

    /** Whether a point is inside the place. [slackM] widens it (used when leaving, so a fix that jitters at the edge does not flip back and forth). */
    fun contains(pLat: Double, pLng: Double, slackM: Int = 0): Boolean = distanceM(lat, lng, pLat, pLng) <= radiusM + slackM

    companion object {
        const val MIN_RADIUS = 100
        const val MAX_RADIUS = 5000
        const val DEFAULT_RADIUS = 200

        fun parse(s: String?): Place? {
            if (s.isNullOrBlank()) return null
            val head = s.substringBefore('|'); val name = if (s.contains('|')) s.substringAfter('|').trim() else ""
            val parts = head.split(',').map { it.trim() }
            if (parts.size != 3) return null
            val la = parts[0].toDoubleOrNull() ?: return null
            val ln = parts[1].toDoubleOrNull() ?: return null
            val r = parts[2].toIntOrNull() ?: return null
            if (la !in -90.0..90.0 || ln !in -180.0..180.0 || r !in MIN_RADIUS..MAX_RADIUS) return null
            return Place(la, ln, r, name.take(40))
        }

        /** Great-circle distance in metres (haversine). */
        fun distanceM(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
            val r = 6_371_000.0
            val dLat = Math.toRadians(lat2 - lat1); val dLng = Math.toRadians(lng2 - lng1)
            val a = sin(dLat / 2).pow(2) + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLng / 2).pow(2)
            return 2 * r * asin(sqrt(a.coerceIn(0.0, 1.0)))
        }
    }
}

/** Remembers, per flow, whether the phone was inside its place at the last fix and reports the moment that changes. Pure Kotlin, unit-tested. */
class PlaceTracker {
    enum class Move { ARRIVED, LEFT }

    private val inside = HashMap<String, Boolean>()

    /** The first fix for a flow only sets the starting state (no event). After that, going in or out gives an event. */
    fun update(flowId: String, place: Place, lat: Double, lng: Double): Move? {
        val was = inside[flowId]
        val now = if (was == true) place.contains(lat, lng, slackM = place.radiusM / 5) else place.contains(lat, lng)
        inside[flowId] = now
        return when {
            was == null || was == now -> null
            now -> Move.ARRIVED
            else -> Move.LEFT
        }
    }

    fun forgetExcept(ids: Set<String>) { inside.keys.retainAll(ids) }
}
