package com.jaylynnconsulting.videoplayer

/**
 * Decides when the car is safely parked: the phone must stay slow and keep sending fresh location
 * fixes for a few seconds before video may be shown. Anything uncertain (no permission, no fix,
 * old fix, unknown speed) counts as not parked.
 */
 /*
class ParkedVideoGate(
    private val maxSpeedMps: Float = MAX_PARKED_SPEED_MPS,
    private val stationaryMs: Long = STATIONARY_MS,
    private val staleMs: Long = STALE_MS,
) {
    private var hasPreviousFix = false
    private var previousLatitude = 0.0
    private var previousLongitude = 0.0
    private var previousFixAtMs = 0L
    private var stationarySinceMs: Long? = null
    private var stationaryFixes = 0
    private var lastFixAtMs = 0L
    var motionDetected = false
        private set

    /** A fresh location fix arrived now. Pass the provider's speed only when it has one. */
    fun onLocation(latitude: Double, longitude: Double, speedMps: Float?, nowMs: Long) {
        if (!latitude.isFinite() || !longitude.isFinite()) return
        val speed = validSpeed(speedMps) ?: speedFromPrevious(latitude, longitude, nowMs)
        motionDetected = speed != null && speed > maxSpeedMps
        if (speed != null && speed <= maxSpeedMps) {
            if (stationarySinceMs == null) {
                stationarySinceMs = nowMs
                stationaryFixes = 1
            } else {
                stationaryFixes++
            }
        } else {
            clearStationary()
        }
        previousLatitude = latitude
        previousLongitude = longitude
        previousFixAtMs = nowMs
        hasPreviousFix = true
        lastFixAtMs = nowMs
    }

    /** True only while permission is there, fixes are fresh and the phone has been still long enough. */
    fun isParked(nowMs: Long, hasPermission: Boolean): Boolean {
        if (!hasPermission) {
            reset()
            return false
        }
        if (!hasPreviousFix) return false
        if (nowMs - lastFixAtMs >= staleMs) {
            clearStationary()
            return false
        }
        val since = stationarySinceMs ?: return false
        // One fix alone is not enough: the phone has to keep reporting that it is still.
        return stationaryFixes >= 2 && nowMs - since >= stationaryMs
    }

    fun reset() {
        motionDetected = false
        hasPreviousFix = false
        clearStationary()
        lastFixAtMs = 0L
        previousFixAtMs = 0L
    }

    private fun clearStationary() {
        stationarySinceMs = null
        stationaryFixes = 0
    }

    private fun validSpeed(speedMps: Float?): Float? =
        speedMps?.takeIf { it.isFinite() && it >= 0f }

    private fun speedFromPrevious(latitude: Double, longitude: Double, nowMs: Long): Float? {
        if (!hasPreviousFix) return null
        val elapsedMs = nowMs - previousFixAtMs
        if (elapsedMs <= 0L) return null
        val meters = MapMath.distanceMeters(previousLatitude, previousLongitude, latitude, longitude)
        return (meters / (elapsedMs / 1000.0)).toFloat()
    }

    companion object {
        /** About 5 km/h: GPS wobble at a standstill stays below it. */
        const val MAX_PARKED_SPEED_MPS = 5f / 3.6f
        const val STATIONARY_MS = 3_000L
        /**
         * A phone standing still gets fixes only every 20-30 seconds from the network and fused
         * providers, so a short gap is normal. A longer silence means the location was lost.
         */
        const val STALE_MS = 25_000L
    }
}
*/
