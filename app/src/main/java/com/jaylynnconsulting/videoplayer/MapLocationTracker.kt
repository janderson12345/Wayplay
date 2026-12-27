package com.jaylynnconsulting.videoplayer

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
/*
/** True when the app may read the phone's location, even only approximately. */
fun Context.hasLocationPermission(): Boolean =
    ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

/** Reports the phone's location from whichever providers are on, always on the main thread. */
class MapLocationTracker(private val context: Context, private val onLocation: (Location) -> Unit) {
    private val handler = Handler(Looper.getMainLooper())
    private val manager: LocationManager? = context.getSystemService(LocationManager::class.java)
    private var running = false
    private var destroyed = false
    private var wanted = false
    private var retryScheduled = false

    private val retryPermission = Runnable { startOnMain() }

    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            onLocation(location)
        }
    }

    fun start() {
        wanted = true
        handler.post(::startOnMain)
    }

    fun stop() {
        wanted = false
        handler.post(::stopOnMain)
    }

    /** Stops for good: a late permission result cannot turn updates back on after the session is gone. */
    fun destroy() {
        handler.post {
            destroyed = true
            wanted = false
            stopOnMain()
        }
    }

    private fun stopOnMain() {
        retryScheduled = false
        handler.removeCallbacks(retryPermission)
        if (!running) return
        running = false
        try {
            manager?.removeUpdates(listener)
        } catch (_: RuntimeException) {
            // The provider went away first; nothing left to stop.
        }
    }

    @SuppressLint("MissingPermission") // Checked just below.
    private fun startOnMain() {
        if (running || destroyed || !wanted) return
        val locationManager = manager ?: return
        if (!context.hasLocationPermission()) {
            // Permission can be granted on the phone while the map stays open; look again shortly.
            if (!retryScheduled) {
                retryScheduled = true
                handler.postDelayed(retryPermission, PERMISSION_RETRY_MS)
            }
            return
        }
        retryScheduled = false
        running = true
        val providers = try {
            locationManager.getProviders(true)
        } catch (_: RuntimeException) {
            emptyList()
        }
        // Show the last place the phone knew straight away; a fresh fix can take a moment.
        providers.mapNotNull { provider ->
            try {
                locationManager.getLastKnownLocation(provider)
            } catch (_: RuntimeException) {
                null
            }
        }.maxByOrNull { it.time }?.let(onLocation)
        for (provider in providers) {
            try {
                locationManager.requestLocationUpdates(provider, UPDATE_INTERVAL_MS, 0f, listener, Looper.getMainLooper())
            } catch (_: RuntimeException) {
                // This provider is off limits; another one may still work.
            }
        }
    }

    private companion object {
        const val UPDATE_INTERVAL_MS = 1000L
        const val PERMISSION_RETRY_MS = 500L
    }
}
*/
