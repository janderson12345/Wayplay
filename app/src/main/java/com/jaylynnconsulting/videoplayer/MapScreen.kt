package com.jaylynnconsulting.videoplayer

import android.os.Handler
import android.os.Looper
import androidx.activity.OnBackPressedCallback
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.ScreenManager
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIcon
import androidx.car.app.model.Header
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.launch

/**
 * The car app's one screen, with two windows chosen by motion:
 * - while the car is moving, the full-screen map;
 * - while it is parked, the video side: the head unit library when nothing is playing, or the
 *   film already playing shown over the map surface.
 * The map's parked gate keeps running while the library template is showing, so driving brings
 * the map back by itself; stopping brings the video/library back.
 */
class MapScreen(
    carContext: CarContext,
    private val renderer: MapSurfaceRenderer,
    private val onLocationGranted: () -> Unit,
) : Screen(carContext) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val library = CarLibrary(
        carContext,
        onChanged = { if (!screenDestroyed) invalidate() },
        onPlay = { server, item -> chooseVideo(server, item) },
        onAddServer = {
            if (renderer.checkingAtStartup) {
                CarToast.makeText(carContext, R.string.map_waiting_for_location, CarToast.LENGTH_SHORT).show()
            } else if (renderer.isParked && !renderer.isStartingPlayback) {
                openServerSetup()
            }
        },
        onRemoveServer = ::confirmRemoval,
    )

    private var setup: Screen? = null
    private var controls: PlaybackMenu? = null

    private fun openServerSetup() {
        if (setup != null) return
        val screen = CarServerSetup(carContext) { renderer.isParked }
        setup = screen
        screenManager.pushForResult(screen) { setup = null }
    }

    private fun confirmRemoval(server: Saved) {
        if (renderer.checkingAtStartup) {
            CarToast.makeText(carContext, R.string.map_waiting_for_location, CarToast.LENGTH_SHORT).show()
            return
        }
        if (!renderer.isParked || renderer.isStartingPlayback || setup != null) return
        val screen = object : Screen(carContext) {
            override fun onGetTemplate(): Template {
                val name = server.name.ifBlank { server.kind.label }
                return MessageTemplate.Builder(carContext.getString(R.string.car_remove_message, name))
                    .setHeader(Header.Builder().setTitle(carContext.getString(R.string.remove_title))
                        .setStartHeaderAction(Action.BACK).build())
                    .addAction(Action.Builder().setTitle(carContext.getString(android.R.string.cancel))
                        .setOnClickListener { finish() }.build())
                    .addAction(Action.Builder().setTitle(carContext.getString(R.string.remove))
                        .setOnClickListener {
                            if (!renderer.isParked || setup !== this) return@setOnClickListener
                            val servers = Servers(carContext)
                            val api = servers.source(server.id)
                            CustomAutoService.instance?.stopForRemovedServer(server.id)
                            servers.remove(server.id)
                            if (api != null) reports.launch { runCatching { api.signOut() } }
                            finish()
                        }.build())
                    .build()
            }
        }
        setup = screen
        screenManager.pushForResult(screen) { setup = null }
    }

    /** True only while the driver is choosing in the library instead of watching the loaded film. */
    private var libraryOpen = false
    private var startingTitle: String? = null
    private var screenDestroyed = false
    private var inPanMode = false

    private val backCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            // While a chosen film is starting, stay on the spinner.
            if (renderer.isStartingPlayback) return
            if (library.canGoBack()) {
                library.back()
                updateBackCallback()
            } else if (libraryOpen && renderer.hasActivePlayback) {
                // Root of the library over a loaded film: back returns to the video window.
                libraryOpen = false
                updateBackCallback()
                invalidate()
            }
        }
    }

    init {
        renderer.onTrackMenu = ::openControls
        carContext.onBackPressedDispatcher.addCallback(this, backCallback)
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                screenDestroyed = true
                renderer.onTrackMenu = null
                library.close()
                mainHandler.removeCallbacksAndMessages(null)
            }
        })
    }

    private fun currentMode(): CarWindow =
        carWindow(renderer.isParked, renderer.hasActivePlayback, libraryOpen || renderer.isStartingPlayback, renderer.checkingAtStartup)

    /** Called by the renderer when parked state or playback changes. */
    fun onRendererChanged() {
        if (screenDestroyed) return
        if (!renderer.isParked) setup?.finish()
        if (renderer.parkedPlayer == null) controls?.finish()
        val active = renderer.hasActivePlayback
        val starting = renderer.isStartingPlayback
        if (!active && !starting) {
            // With nothing loaded, the browser is just the parked view; there is nothing to return to.
            libraryOpen = false
        }
        if (!starting) startingTitle = null
        var opened = false
        if (currentMode() == CarWindow.BROWSER && !library.isStarted()) {
            // open() invalidates through its own state change.
            library.open()
            opened = true
        }
        updateBackCallback()
        if (!opened) invalidate()
    }

    private fun chooseVideo(server: String, item: Item) {
        if (renderer.checkingAtStartup) {
            CarToast.makeText(carContext, R.string.map_waiting_for_location, CarToast.LENGTH_SHORT).show()
            return
        }
        if (!renderer.isParked || renderer.isStartingPlayback) return
        startingTitle = item.name
        // The controller can report the new item synchronously inside startPlayback.
        // Only an explicit request to browse should keep the list over a loaded movie.
        libraryOpen = false
        renderer.startPlayback(server, item.id)
    }

    private fun canLeaveBrowser(): Boolean = library.canGoBack() || (libraryOpen && renderer.hasActivePlayback)

    private fun updateBackCallback() {
        val mode = currentMode()
        backCallback.isEnabled = mode == CarWindow.BROWSER && (renderer.isStartingPlayback || canLeaveBrowser())
    }

    override fun onGetTemplate(): Template {
        val mode = currentMode()
        if (mode == CarWindow.BROWSER && !library.isStarted()) {
            // Start the very first list load after onGetTemplate returns, not inside it.
            mainHandler.post {
                if (!screenDestroyed && !library.isStarted()) {
                    library.open()
                }
            }
        }
        updateBackCallback()
        return when (mode) {
            CarWindow.MAP -> mapTemplate(videoWindow = false)
            CarWindow.VIDEO -> mapTemplate(videoWindow = true)
            CarWindow.BROWSER -> library.template(
                showBack = !renderer.isStartingPlayback && canLeaveBrowser(),
                loading = renderer.isStartingPlayback,
                loadingTitle = startingTitle ?: carContext.getString(R.string.loading),
            )
        }
    }

    private fun openControls(type: Int?) {
        if (renderer.parkedPlayer == null || controls != null || currentMode() != CarWindow.VIDEO) return
        val menu = PlaybackMenu(carContext, type) { renderer.parkedPlayer }
        controls = menu
        screenManager.pushForResult(menu) { controls = null }
    }

    private fun mapTemplate(videoWindow: Boolean): NavigationTemplate {
        val actionStrip = ActionStrip.Builder()
        if (videoWindow) {
            // Parked with a film: let the driver pick another one without going to the phone.
            actionStrip.addAction(libraryAction())
            actionStrip.addAction(Action.Builder()
                .setIcon(actionIcon(R.drawable.ic_car_controls))
                .setOnClickListener { openControls(null) }.build())
        } else {
            actionStrip.addAction(recenterAction())
        }
        val builder = NavigationTemplate.Builder()
            // Required by the builder even though the map controls live in the map action strip.
            .setActionStrip(actionStrip.build())
        if (!videoWindow) {
            val mapActionStrip = ActionStrip.Builder()
                .addAction(panAction())
                .addAction(zoomAction(R.drawable.ic_map_zoom_out, -1.0))
                .addAction(zoomAction(R.drawable.ic_map_zoom_in, 1.0))
                .build()
            builder
                .setMapActionStrip(mapActionStrip)
                .setPanModeListener { panning ->
                    inPanMode = panning
                    if (panning) {
                        renderer.onUserPan()
                        CarToast.makeText(carContext, R.string.map_pan_hint, CarToast.LENGTH_LONG).show()
                    }
                    invalidate()
                }
        }
        return builder.build()
    }

    private fun actionIcon(icon: Int, tint: CarColor? = null): CarIcon {
        val builder = CarIcon.Builder(IconCompat.createWithResource(carContext, icon))
        if (tint != null) builder.setTint(tint)
        return builder.build()
    }

    private fun panAction(): Action =
        Action.Builder(Action.PAN)
            .setIcon(actionIcon(R.drawable.ic_map_pan, if (inPanMode) CarColor.BLUE else null))
            .build()

    private fun libraryAction(): Action =
        Action.Builder()
            .setIcon(actionIcon(R.drawable.ic_map_library))
            .setOnClickListener {
                if (!renderer.isParked || renderer.isStartingPlayback) return@setOnClickListener
                libraryOpen = true
                startingTitle = null
                val wasStarted = library.isStarted()
                updateBackCallback()
                if (!wasStarted) library.open() else invalidate()
            }
            .build()

    private fun recenterAction(): Action =
        Action.Builder()
            .setIcon(actionIcon(R.drawable.ic_map_recenter))
            .setOnClickListener {
                if (!carContext.hasLocationPermission()) {
                    // Let the driver ask for location again, rather than needing to leave the app.
                    carContext.getCarService(ScreenManager::class.java)
                        .push(LocationPermissionScreen(carContext, onLocationGranted))
                } else if (!renderer.recenter()) {
                    CarToast.makeText(carContext, R.string.map_waiting_for_location, CarToast.LENGTH_LONG).show()
                }
                invalidate()
            }
            .build()

    private fun zoomAction(icon: Int, delta: Double): Action =
        Action.Builder()
            .setIcon(actionIcon(icon))
            .setOnClickListener { renderer.zoomBy(delta) }
            .build()
}

/** The two car windows, chosen by motion: the map while moving, the video side while parked. */
internal enum class CarWindow { MAP, VIDEO, BROWSER }

internal fun carWindow(
    parked: Boolean, activePlayback: Boolean, libraryOpen: Boolean, checkingAtStartup: Boolean = false,
): CarWindow = when {
    checkingAtStartup -> CarWindow.BROWSER
    !parked -> CarWindow.MAP
    activePlayback && !libraryOpen -> CarWindow.VIDEO
    else -> CarWindow.BROWSER
}
