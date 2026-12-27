package com.jaylynnconsulting.videoplayer

import android.Manifest
import android.content.Intent
import android.content.res.Configuration
import android.os.Handler
import android.os.Looper
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.ScreenManager
import androidx.car.app.Session
import androidx.car.app.model.Action
import androidx.car.app.model.Header
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Template
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner

/** One run of the Android Auto map: the drawing surface and the phone's location, across screens. */
class MapSession : Session() {
    private var renderer: MapSurfaceRenderer? = null
    private var tracker: MapLocationTracker? = null

    override fun onCreateScreen(intent: Intent): Screen {
        val renderer = MapSurfaceRenderer(carContext, lifecycle)
        val tracker = MapLocationTracker(carContext) { location -> renderer.onLocation(location) }
        this.renderer = renderer
        this.tracker = tracker
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                tracker.start()
            }

            override fun onStop(owner: LifecycleOwner) {
                tracker.stop()
            }

            override fun onDestroy(owner: LifecycleOwner) {
                tracker.destroy()
            }
        })

        val screen = MapScreen(carContext, renderer) { tracker.start() }
        renderer.onStateChanged = { screen.onRendererChanged() }
        if (carContext.hasLocationPermission()) {
            tracker.start()
            return screen
        }
        // Keep the map underneath the permission screen, so it is already there when the prompt closes.
        carContext.getCarService(ScreenManager::class.java).push(screen)
        return LocationPermissionScreen(carContext) { tracker.start() }
    }

    override fun onCarConfigurationChanged(newConfiguration: Configuration) {
        renderer?.onCarConfigurationChanged()
    }
}

/**
 * Asks for the phone's location. Android may refuse to open the permission dialog from the car
 * (it is a background activity start), so the screen also keeps watching for permission granted
 * from the phone app and says so when the car prompt doesn't come up.
 */
class LocationPermissionScreen(carContext: CarContext, private val onGranted: () -> Unit) : Screen(carContext) {
    private val handler = Handler(Looper.getMainLooper())
    private var polling = false
    private var promptAttempted = false

    private val poll = object : Runnable {
        override fun run() {
            if (!polling) return
            if (carContext.hasLocationPermission()) {
                onGranted()
                finish()
                return
            }
            handler.postDelayed(this, PERMISSION_POLL_MS)
        }
    }

    private val checkAfterPrompt = Runnable {
        if (!carContext.hasLocationPermission()) return@Runnable
        onGranted()
        finish()
    }

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                polling = true
                handler.post(poll)
            }

            override fun onStop(owner: LifecycleOwner) {
                polling = false
                handler.removeCallbacks(poll)
            }

            override fun onDestroy(owner: LifecycleOwner) {
                polling = false
                handler.removeCallbacksAndMessages(null)
            }
        })
    }

    override fun onGetTemplate(): Template {
        val allow = Action.Builder()
            .setTitle(carContext.getString(R.string.map_permission_allow))
            .setOnClickListener {
                if (carContext.hasLocationPermission()) {
                    onGranted()
                    finish()
                    return@setOnClickListener
                }
                promptAttempted = true
                // Works on hosts where the car can show the Android permission dialog.
                carContext.requestPermissions(
                    listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                ) { approved, _ ->
                    if (approved.isNotEmpty() || carContext.hasLocationPermission()) {
                        onGranted()
                        finish()
                    } else {
                        invalidate()
                    }
                }
                // If the dialog was blocked, explain where to allow it after the attempt.
                handler.postDelayed({ invalidate() }, 700)
                handler.postDelayed(checkAfterPrompt, 700)
            }
            .build()
        val header = Header.Builder()
            .setTitle(carContext.getString(R.string.map_permission_title))
            .setStartHeaderAction(Action.BACK)
            .build()
        val message = if (promptAttempted) R.string.map_permission_message_phone else R.string.map_permission_message
        return MessageTemplate.Builder(carContext.getString(message))
            .setHeader(header)
            .addAction(allow)
            .build()
    }

    private companion object {
        const val PERMISSION_POLL_MS = 500L
    }
}
