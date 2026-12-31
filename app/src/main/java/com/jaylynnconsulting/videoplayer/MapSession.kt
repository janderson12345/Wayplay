package com.jaylynnconsulting.videoplayer

import android.content.Intent
import android.content.res.Configuration
import androidx.car.app.Screen
import androidx.car.app.ScreenManager
import androidx.car.app.Session

/** One run of the Android Auto map, across screens. */
class MapSession : Session() {
    private var renderer: MapSurfaceRenderer? = null

    override fun onCreateScreen(intent: Intent): Screen {
        val renderer = MapSurfaceRenderer(carContext, lifecycle)
        this.renderer = renderer
        val screen = MapScreen(carContext, renderer)
        renderer.onStateChanged = { screen.onRendererChanged() }

        if (!Directions.isRequest(intent)) return screen
        // Opened by "navigate to ...": the map goes underneath, for "back".
        carContext.getCarService(ScreenManager::class.java).push(screen)
        return DirectionsScreen(carContext, Directions.mapsUri(intent.dataString))
    }

    /** "Navigate to ..." with the app already open. */
    override fun onNewIntent(intent: Intent) {
        if (!Directions.isRequest(intent)) return
        val screens = carContext.getCarService(ScreenManager::class.java)
        screens.popToRoot()
        screens.push(DirectionsScreen(carContext, Directions.mapsUri(intent.dataString)))
    }

    override fun onCarConfigurationChanged(newConfiguration: Configuration) {
        renderer?.onCarConfigurationChanged()
    }
}
