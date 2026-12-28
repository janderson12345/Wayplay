package com.jaylynnconsulting.videoplayer

import android.app.Presentation
import android.content.ComponentName
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.location.Location
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.Scroller
import androidx.annotation.OptIn
import androidx.car.app.AppManager
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import androidx.media3.session.SessionToken
import androidx.media3.ui.PlayerView
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.Projection
import org.osmdroid.views.overlay.Overlay
import org.osmdroid.views.overlay.TilesOverlay
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Draws the osmdroid map onto the Surface the car host provides: a VirtualDisplay and a
 * Presentation hold the real MapView, and the host's gesture callbacks pan and zoom it.
 *
 * While the car has been parked for a few seconds, the current video plays in place of the map.
 * If it starts moving, loses its location or its permission, the map comes back and playback pauses.
 */
@OptIn(UnstableApi::class)
class MapSurfaceRenderer(
    private val carContext: CarContext,
    private val lifecycle: Lifecycle,
) : DefaultLifecycleObserver, SurfaceCallback {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var presentation: Presentation? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var mapView: MapView? = null
    private var playerView: PlayerView? = null
    private var overlay: MovieOverlay? = null
    var onTrackMenu: ((Int) -> Unit)? = null
    private var locationOverlay: LocationOverlay? = null
    private var mapResumed = false
    private var resumed = false
    private var destroyed = false

    //private val gate = ParkedVideoGate()
    //private var gateTickerRunning = false
    private var parked = true
    var checkingAtStartup = false
        private set
    private var startupDeadline = 0L
    private var videoShowing = false
    private var pausedByGate = false
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var controllerUnavailable = false
    private var pendingPlay: Pair<String, String>? = null
    private var selectionInFlight = false
    private var startingPlayback = false
    private var playbackError: String? = null

    /** Told on the main thread whenever the parked state or playback changes; the screen redraws. */
    var onStateChanged: (() -> Unit)? = null

    val isParked: Boolean get() = parked
    val parkedPlayer: Player? get() = controller?.takeIf { resumed && parked && !destroyed && hasActivePlayback }

    /** Something is loaded in the player and has not failed, so the video window applies. */
    val hasActivePlayback: Boolean
        get() = playbackError == null &&
            controller?.let { it.currentMediaItem != null && it.playerError == null } == true

    /** A chosen film is being looked up and loaded; the browser shows its spinner. */
    val isStartingPlayback: Boolean get() = startingPlayback

    /** Keep the loading screen up until ExoPlayer has selected a video track for the new item. */
    val isPreparingVideo: Boolean
        get() = startingPlayback || controller?.let { player ->
            hasActivePlayback && player.playbackState != Player.STATE_ENDED && !hasVideo(player)
        } == true

    private var surfaceWidth = 0
    private var surfaceHeight = 0
    private var visibleArea: Rect? = null

    private var lastLocation: Location? = null
    private var followLocation = true
    private var centeredOnLocation = false

    private var scrollRemainderX = 0f
    private var scrollRemainderY = 0f

    private val scroller = Scroller(carContext)
    private var flingLastX = 0
    private var flingLastY = 0
    private val flingTick = object : Runnable {
        override fun run() {
            val map = mapView ?: return
            if (!scroller.computeScrollOffset()) return
            val x = scroller.currX
            val y = scroller.currY
            map.controller.scrollBy(x - flingLastX, y - flingLastY)
            flingLastX = x
            flingLastY = y
            if (!scroller.isFinished) mainHandler.postDelayed(this, FRAME_MS)
        }
    }

/*
    private val gateTick = object : Runnable {
        override fun run() {
            if (destroyed || !resumed) {
                gateTickerRunning = false
                return
            }
            evaluateGate(SystemClock.elapsedRealtime())
            mainHandler.postDelayed(this, GATE_TICK_MS)
        }
    }
*/
    init {
        lifecycle.addObserver(this)
    }

    override fun onCreate(owner: LifecycleOwner) {
        carContext.getCarService(AppManager::class.java).setSurfaceCallback(this)
    }

    override fun onResume(owner: LifecycleOwner) {
        resumed = true
        startupDeadline = SystemClock.elapsedRealtime() //+ ParkedVideoGate.STALE_MS
        // A new MapSession can be created when Android Auto returns from its app selector while
        // CustomAutoService keeps playback alive. Reconnect so the screen can recover that video.
        ensureController()
        val map = mapView
        if (map != null && !mapResumed) {
            map.onResume()
            mapResumed = true
        }
        //startGateTicker()
        //evaluateGate(SystemClock.elapsedRealtime())
        // Android Auto may briefly pause this screen while showing its launcher or dashboard.
        // That is not evidence that the car started moving; restore the parked video if it was up.
        syncVideo()
        notifyStateChanged()
    }

    override fun onPause(owner: LifecycleOwner) {
        resumed = false
        //stopGateTicker()
        //gate.reset()
        stopFling()
        val map = mapView
        if (map != null && mapResumed) {
            map.onPause()
            mapResumed = false
        }
        // Leaving the app does not stop the film or change the last known parked state.
        // syncVideo hides the car surface while paused, then onResume restores it.
        syncVideo()
    }

    override fun onStop(owner: LifecycleOwner) {
        //stopGateTicker()
        stopFling()
    }

    override fun onDestroy(owner: LifecycleOwner) {
        destroyed = true
        onStateChanged = null
        //stopGateTicker()
        stopFling()
        tearDownSurface()
        releaseController()
    }

    fun onCarConfigurationChanged() {
        runOnMain { applyDarkMode() }
    }

    /** A new phone location: move the dot, and keep it in the middle while following it. */
    /*
    fun onLocation(location: Location) {
        runOnMain {
            val copy = Location(location)
            lastLocation = copy
            locationOverlay?.location = copy
            val map = mapView
            if (followLocation && map != null) centerOnLocation(map, copy)
            map?.invalidate()

            // The gate also runs while the browser template is showing (no map surface), so a
            // moving car switches back to the map even when no surface is attached.
            if (resumed) {
                val nowMs = SystemClock.elapsedRealtime()
                // The tracker sends the last known place straight away; only a fresh fix counts.
                val ageMs = location.elapsedRealtimeNanos.takeIf { it > 0L }
                    ?.let { nowMs - it / 1_000_000L }
                val speed = if (copy.hasSpeed()) copy.speed else null
                Log.d(TAG, "Fix ${copy.provider} age=${ageMs}ms speed=$speed acc=${copy.accuracy}")
                if (ageMs != null && ageMs <= ParkedVideoGate.STALE_MS) {
                    gate.onLocation(copy.latitude, copy.longitude, speed, nowMs)
                    evaluateGate(nowMs)
                }
            }
        }
    }
*/

    /** Centers on the phone's location again and follows it from now on. False when none is known yet. */
    fun recenter(): Boolean {
        followLocation = true
        val map = mapView
        val location = lastLocation ?: return false
        if (map != null) {
            runOnMain {
                centerOnLocation(map, location)
                map.invalidate()
            }
        }
        return true
    }

    /** The driver took hold of the map, so let them look around without the location pulling it back. */
    fun onUserPan() {
        if (videoShowing) return
        followLocation = false
        stopFling()
    }

    fun zoomBy(delta: Double) {
        runOnMain {
            if (videoShowing) return@runOnMain
            val map = mapView ?: return@runOnMain
            val target = MapMath.clampZoom(map.zoomLevelDouble, delta, map.minZoomLevel, map.maxZoomLevel)
            val (x, y) = zoomFocus(map, -1f, -1f)
            zoomAround(map, target, x, y)
        }
    }

    /** Zooms at once (no animation, so quick pinches are not dropped), keeping [focusX]/[focusY] in place. */
    private fun zoomAround(map: MapView, targetZoom: Double, focusX: Int, focusY: Int) {
        if (targetZoom == map.zoomLevelDouble) return
        val focus = map.projection.fromPixels(focusX, focusY)
        map.controller.setZoom(targetZoom)
        val moved = map.projection.toPixels(focus, null)
        val dx = moved.x - focusX
        val dy = moved.y - focusY
        if (dx != 0 || dy != 0) map.controller.scrollBy(dx, dy)
        map.invalidate()
    }

    private fun centerOnLocation(map: MapView, location: Location) {
        if (!centeredOnLocation) {
            map.controller.setZoom(DEFAULT_ZOOM)
            centeredOnLocation = true
        }
        map.controller.setCenter(GeoPoint(location.latitude, location.longitude))
    }

    override fun onSurfaceAvailable(surfaceContainer: SurfaceContainer) {
        runOnMain {
            tearDownSurface()
            showSurface(surfaceContainer)
        }
    }

    override fun onSurfaceDestroyed(surfaceContainer: SurfaceContainer) {
        runOnMain { tearDownSurface() }
    }

    override fun onVisibleAreaChanged(visibleArea: Rect) {
        val copy = Rect(visibleArea)
        runOnMain {
            this.visibleArea = copy
            overlay?.setArea(copy)
            applyVisibleArea()
        }
    }

    override fun onClick(x: Float, y: Float) = runOnMain {
        if (!videoShowing || parkedPlayer == null || !x.isFinite() || !y.isFinite()) return@runOnMain
        overlay?.tap(x, y)
    }

    override fun onScroll(distanceX: Float, distanceY: Float) {
        runOnMain {
            if (videoShowing) return@runOnMain
            val map = mapView ?: return@runOnMain
            stopFling()
            followLocation = false
            // Some hosts send small fractions per event; keep the rest for the next one.
            scrollRemainderX += distanceX
            scrollRemainderY += distanceY
            val dx = scrollRemainderX.roundToInt()
            val dy = scrollRemainderY.roundToInt()
            scrollRemainderX -= dx
            scrollRemainderY -= dy
            if (dx != 0 || dy != 0) map.controller.scrollBy(dx, dy)
        }
    }

    override fun onFling(velocityX: Float, velocityY: Float) {
        runOnMain {
            if (videoShowing || mapView == null) return@runOnMain
            followLocation = false
            scrollRemainderX = 0f
            scrollRemainderY = 0f
            stopFling()
            // scrollBy moves the content the other way to its delta, so the scroller runs opposite
            // to the finger's velocity: the map keeps moving the way the finger was going.
            scroller.fling(
                0, 0, -velocityX.roundToInt(), -velocityY.roundToInt(),
                Int.MIN_VALUE, Int.MAX_VALUE, Int.MIN_VALUE, Int.MAX_VALUE,
            )
            flingLastX = 0
            flingLastY = 0
            mainHandler.post(flingTick)
        }
    }

    override fun onScale(focusX: Float, focusY: Float, scaleFactor: Float) {
        val delta = MapMath.zoomDelta(scaleFactor)
        if (delta == 0.0) return
        runOnMain {
            if (videoShowing) return@runOnMain
            stopFling()
            val map = mapView ?: return@runOnMain
            val target = MapMath.clampZoom(map.zoomLevelDouble, delta, map.minZoomLevel, map.maxZoomLevel)
            val (x, y) = zoomFocus(map, focusX, focusY)
            zoomAround(map, target, x, y)
        }
    }

    /** The focal point, except when following the location (or the host gave none): zoom on the middle. */
    private fun zoomFocus(map: MapView, focusX: Float, focusY: Float): Pair<Int, Int> {
        val area = visibleArea?.takeIf { !it.isEmpty }
        val centerX = area?.centerX() ?: (map.width / 2)
        val centerY = area?.centerY() ?: (map.height / 2)
        val x = if (!followLocation && focusX >= 0f) focusX.roundToInt() else centerX
        val y = if (!followLocation && focusY >= 0f) focusY.roundToInt() else centerY
        return x to y
    }

    private fun showSurface(container: SurfaceContainer) {
        surfaceWidth = container.width
        surfaceHeight = container.height
        val display = try {
            carContext.getSystemService(DisplayManager::class.java)
                ?.createVirtualDisplay(DISPLAY_NAME, container.width, container.height, container.dpi, container.surface, 0)
        } catch (e: Exception) {
            Log.w(TAG, "Could not make a display for the map", e)
            null
        } ?: return
        virtualDisplay = display

        val presentation = Presentation(carContext, display.display)
        // TextureView (for the parked video) only draws in a hardware-accelerated window.
        presentation.window?.addFlags(WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED)
        val root = FrameLayout(presentation.context)
        LayoutInflater.from(presentation.context).inflate(R.layout.view_car_surface, root, true)
        playerView = root.findViewById(R.id.car_player)
        if (carContext.carAppApiLevel >= 5) {
            overlay = MovieOverlay(presentation.context).also {
                it.onTrackMenu = onTrackMenu
                root.addView(it)
                it.setArea(visibleArea)
            }
        }
        val map = MapView(presentation.context)
        root.addView(
            map, 0,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
        this.presentation = presentation
        mapView = map
        configureMap(map, container)
        val location = LocationOverlay(presentation.context).apply { this.location = lastLocation }
        locationOverlay = location
        map.overlays.add(location)
        map.overlays.add(AttributionOverlay(presentation.context) { visibleArea })

        presentation.setContentView(root)
        try {
            presentation.show()
        } catch (e: Exception) {
            Log.w(TAG, "Could not show the map on the car surface", e)
            tearDownSurface()
            return
        }
        mapResumed = false
        if (resumed) {
            map.onResume()
            mapResumed = true
            //startGateTicker()
            //evaluateGate(SystemClock.elapsedRealtime())
        }
        syncVideo()
    }

    private fun configureMap(map: MapView, container: SurfaceContainer) {
        map.setTileSource(TileSourceFactory.MAPNIK)
        map.zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
        // The car host sends gestures through SurfaceCallback, not as ordinary View touches.
        map.setMultiTouchControls(false)
        map.setFlingEnabled(false)
        map.setTilesScaledToDpi(true)
        applyDarkMode()
        val area = visibleArea?.takeIf { !it.isEmpty }
        val offsetX = if (area != null) area.centerX() - container.width / 2 else 0
        val offsetY = if (area != null) area.centerY() - container.height / 2 else 0
        map.setMapCenterOffset(offsetX, offsetY)

        val location = lastLocation
        if (location != null) {
            map.controller.setZoom(DEFAULT_ZOOM)
            map.controller.setCenter(GeoPoint(location.latitude, location.longitude))
            centeredOnLocation = true
        } else {
            map.controller.setZoom(WORLD_ZOOM)
            map.controller.setCenter(GeoPoint(0.0, 0.0))
            centeredOnLocation = false
        }
    }

    private fun applyDarkMode() {
        val map = mapView ?: return
        val dark = carContext.isDarkMode
        map.overlayManager.tilesOverlay.setColorFilter(if (dark) TilesOverlay.INVERT_COLORS else null)
        map.setBackgroundColor(if (dark) DARK_BACKGROUND else LIGHT_BACKGROUND)
        map.invalidate()
    }

    /** Keep the map's middle in the part the car UI leaves uncovered. */
    private fun applyVisibleArea() {
        val map = mapView ?: return
        val area = visibleArea
        val width = if (surfaceWidth > 0) surfaceWidth else map.width
        val height = if (surfaceHeight > 0) surfaceHeight else map.height
        val offsetX = if (area != null && !area.isEmpty) area.centerX() - width / 2 else 0
        val offsetY = if (area != null && !area.isEmpty) area.centerY() - height / 2 else 0
        if (map.mapCenterOffsetX == offsetX && map.mapCenterOffsetY == offsetY) return
        if (map.isLayoutOccurred) {
            // The point under the visible middle stays there; only the unmasked area moved.
            val center = map.projection.currentCenter
            map.setMapCenterOffset(offsetX, offsetY)
            map.controller.setCenter(center)
        } else {
            map.setMapCenterOffset(offsetX, offsetY)
        }
        map.invalidate()
    }

    private fun tearDownSurface() {
        stopFling()
        scrollRemainderX = 0f
        scrollRemainderY = 0f
        videoShowing = false
        overlay?.bind(null)
        overlay = null
        playerView?.let { if (it.player != null) it.player = null }
        playerView = null
        val map = mapView
        mapView = null
        locationOverlay = null
        if (map != null && mapResumed) safely { map.onPause() }
        mapResumed = false
        val dialog = presentation
        presentation = null
        safely { dialog?.dismiss() }
        if (map != null) safely { map.onDetach() }
        safely { virtualDisplay?.release() }
        virtualDisplay = null
    }

/*
    private fun startGateTicker() {
        if (gateTickerRunning || destroyed) return
        gateTickerRunning = true
        mainHandler.removeCallbacks(gateTick)
        mainHandler.post(gateTick)
    }

    private fun stopGateTicker() {
        if (!gateTickerRunning) return
        gateTickerRunning = false
        mainHandler.removeCallbacks(gateTick)
    }
*/
/*
    /** Re-checks whether the car is parked; called on every fix and by the ticker. */
    private fun evaluateGate(nowMs: Long) {
        if (destroyed || !resumed) {
            val changed = parked
            parked = false
            syncVideo()
            if (changed) notifyStateChanged()
            return
        }
        val hasPermission = true //carContext.hasLocationPermission()
        val parkedNow = true //gate.isParked(nowMs, hasPermission)
        val wasChecking = checkingAtStartup
        //if (parkedNow || gate.motionDetected || !hasPermission || nowMs >= startupDeadline) {
        //    checkingAtStartup = false
        //}
        val wasParked = parked
        if (parkedNow != parked) Log.i(TAG, "Parked for video: $parkedNow")
        parked = parkedNow
        if (parkedNow) {
            if (!wasParked) controllerUnavailable = false
            ensureController()
            if (!wasParked && pausedByGate) {
                pausedByGate = false
                val player = controller
                if (player != null && player.currentMediaItem != null && player.playerError == null &&
                    player.playbackState != Player.STATE_ENDED && !player.isPlaying
                ) {
                    player.play()
                }
            }
        } else if (wasParked) {
            // The car moved, or where it is can no longer be trusted: stop the film and show the map.
            pauseForGate()
        }
        syncVideo()
        if (parkedNow != wasParked || checkingAtStartup != wasChecking) notifyStateChanged()
    }

    /**
     * Pauses whatever is playing (or about to play) because the parked gate failed, and remembers
     * to pick it up again once the car is safely parked. Nothing is paused if it was already still.
     */
    private fun pauseForGate() {
        val player = controller
        if (player == null) {
            if (pendingPlay != null || startingPlayback) {
                pendingPlay = null
                selectionInFlight = false
                startingPlayback = false
                pausedByGate = false
                notifyStateChanged()
            }
            return
        }
        val selectionPending = startingPlayback || selectionInFlight || pendingPlay != null
        val hasMedia = player.currentMediaItem != null
        if (!selectionPending && player.playerError != null) return
        if (!selectionPending && !hasMedia) return
        if (!selectionPending && player.playbackState == Player.STATE_ENDED) return
        val wantsToPlay = player.playWhenReady || player.isPlaying
        if (!selectionPending && !wantsToPlay) return
        // Pause even while the chosen item is still being looked up: the pending play is cancelled
        // (or, if it already reached the player, held paused) instead of starting as the car moves.
        try {
            player.pause()
        } catch (_: RuntimeException) {
            // The player went away first; there is nothing left to pause.
        }
        pausedByGate = true
        CarToast.makeText(carContext, R.string.map_video_paused, CarToast.LENGTH_LONG).show()
    }
*/
    /** Asks the player to start [itemId] from [server]. Only while parked; works before the service connects. */
    fun startPlayback(server: String, itemId: String) {
        if (destroyed || !parked || startingPlayback) return
        playbackError = null
        pausedByGate = false
        pendingPlay = server to itemId
        selectionInFlight = false
        startingPlayback = true
        controllerUnavailable = false
        ensureController()
        flushPendingPlay()
        notifyStateChanged()
    }

    private fun flushPendingPlay() {
        val target = pendingPlay ?: return
        val player = controller ?: return
        pendingPlay = null
        if (!parked) {
            // The car moved before the player was ready: do not start the film.
            selectionInFlight = false
            startingPlayback = false
            pausedByGate = false
            notifyStateChanged()
            return
        }
        try {
            val extras = Bundle().apply { putString(CustomAutoService.SERVER, target.first) }
            selectionInFlight = true
            player.setMediaItem(
                MediaItem.Builder()
                    .setMediaId(target.second)
                    .setRequestMetadata(MediaItem.RequestMetadata.Builder().setExtras(extras).build())
                    .build(),
            )
            player.playWhenReady = true
            player.prepare()
        } catch (e: Exception) {
            Log.w(TAG, "Could not start playback", e)
            selectionInFlight = false
            startingPlayback = false
            failPlayback(e.message ?: carContext.getString(R.string.car_library_play_failed), player)
        }
    }

    private fun ensureController() {
        if (controller != null || controllerFuture != null || controllerUnavailable || destroyed) return
        val token = SessionToken(carContext, ComponentName(carContext, CustomAutoService::class.java))
        val future = MediaController.Builder(carContext, token)
            .setListener(controllerListener)
            .buildAsync()
        controllerFuture = future
        future.addListener({
            if (controllerFuture !== future) return@addListener
            controllerFuture = null
            try {
                val connected = future.get()
                if (destroyed) {
                    connected.release()
                    return@addListener
                }
                controller = connected
                connected.addListener(playbackListener)
                Log.i(TAG, "Connected to the player")
                flushPendingPlay()
                notifyStateChanged()
                syncVideo()
            } catch (e: Exception) {
                controllerUnavailable = true
                Log.w(TAG, "Could not connect to the player", e)
                if (startingPlayback) {
                    startingPlayback = false
                    pendingPlay = null
                    playbackError = carContext.getString(R.string.car_library_play_failed)
                    CarToast.makeText(carContext, playbackError!!, CarToast.LENGTH_LONG).show()
                }
                notifyStateChanged()
            }
        }, ContextCompat.getMainExecutor(carContext))
    }

    private val controllerListener = object : MediaController.Listener {
        override fun onCustomCommand(
            controller: MediaController,
            command: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            when (command.customAction) {
                CustomAutoService.FINISHED -> runOnMain {
                    startingPlayback = false
                    selectionInFlight = false
                    pendingPlay = null
                    notifyStateChanged()
                }

                CustomAutoService.FAILED -> {
                    val message = args.getString(CustomAutoService.MESSAGE)
                        ?: carContext.getString(R.string.car_library_play_failed)
                    runOnMain { failPlayback(message, controller) }
                }
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }
    }

    private fun failPlayback(message: String, player: MediaController?) {
        val failedSelection = startingPlayback || selectionInFlight || pendingPlay != null
        if (!failedSelection && playbackError != null) return
        Log.w(TAG, "Playback failed: $message")
        playbackError = message
        startingPlayback = false
        selectionInFlight = false
        pendingPlay = null
        pausedByGate = false
        if (failedSelection) {
            try {
                player?.clearMediaItems()
            } catch (_: RuntimeException) {
                // The player went away first; nothing left to clear.
            }
        }
        CarToast.makeText(carContext, message, CarToast.LENGTH_LONG).show()
        notifyStateChanged()
        syncVideo()
    }

    private val playbackListener = object : Player.Listener {
        override fun onTracksChanged(tracks: Tracks) = runOnMain {
            notifyStateChanged()
            syncVideo()
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = runOnMain {
            if (selectionInFlight && mediaItem != null) {
                selectionInFlight = false
                startingPlayback = false
            }
            // A play that raced a gate failure must not start once the item arrives.
            val player = controller
            if (pausedByGate && resumed && !parked && player != null && mediaItem != null) {
                safely { player.pause() }
            }
            notifyStateChanged()
            syncVideo()
        }

        override fun onPlaybackStateChanged(playbackState: Int) = runOnMain {
            // Reselecting the same item may reach READY without an item transition.
            if (selectionInFlight && playbackState == Player.STATE_READY && hasActivePlayback) {
                selectionInFlight = false
                startingPlayback = false
                notifyStateChanged()
            }
            notifyStateChanged()
            syncVideo()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) = runOnMain {
            if (!isPlaying) return@runOnMain
            if (resumed && !parked && (pausedByGate || selectionInFlight || startingPlayback)) {
                // Woke up after the gate had already closed: stop it again, keep the resume wish.
                safely { controller?.pause() }
                pausedByGate = true
            } else {
                pausedByGate = false
            }
        }

        override fun onPlayerError(error: PlaybackException) = runOnMain {
            failPlayback(error.localizedMessage ?: error.errorCodeName, controller)
        }
    }

    /** Shows the film over the map only while parked, connected and playing something with video. */
    private fun syncVideo() {
        val player = controller
        val view = playerView
        val map = mapView
        val show = parked && resumed && !destroyed &&
            player != null && view != null && map != null && hasVideo(player)
        if (show) {
            stopFling()
            if (view.player !== player) view.player = player
            if (view.visibility != View.VISIBLE) view.visibility = View.VISIBLE
            overlay?.bind(player)
            if (map.visibility != View.INVISIBLE) map.visibility = View.INVISIBLE
        } else {
            overlay?.bind(null)
            view?.let {
                if (it.player != null) it.player = null
                if (it.visibility != View.GONE) it.visibility = View.GONE
            }
            map?.let { if (it.visibility != View.VISIBLE) it.visibility = View.VISIBLE }
        }
        if (show != videoShowing) Log.i(TAG, "Video over map: $show")
        videoShowing = show
    }

    private fun hasVideo(player: MediaController): Boolean {
        if (player.currentMediaItem == null) return false
        val state = player.playbackState
        if (state == Player.STATE_IDLE || state == Player.STATE_ENDED) return false
        return player.currentTracks.groups.any { group ->
            group.type == C.TRACK_TYPE_VIDEO && group.isSelected
        }
    }

    private fun releaseController() {
        pendingPlay = null
        selectionInFlight = false
        startingPlayback = false
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        controller?.let {
            it.removeListener(playbackListener)
            it.release()
        }
        controller = null
    }

    private fun notifyStateChanged() {
        onStateChanged?.invoke()
    }

    private fun safely(block: () -> Unit) {
        try {
            block()
        } catch (_: RuntimeException) {
            // The window or display was already gone; there is nothing left to clean up.
        }
    }

    private fun stopFling() {
        mainHandler.removeCallbacks(flingTick)
        if (!scroller.isFinished) scroller.forceFinished(true)
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post(block)
    }

    private companion object {
        const val TAG = "MapSurface"
        const val DISPLAY_NAME = "CarMap"
        const val FRAME_MS = 16L
        const val GATE_TICK_MS = 500L
        const val DEFAULT_ZOOM = 15.0
        const val WORLD_ZOOM = 2.0
        val DARK_BACKGROUND = Color.rgb(0x12, 0x12, 0x12)
        val LIGHT_BACKGROUND = Color.rgb(0xE9, 0xE5, 0xDC)
    }
}

/** The blue "you are here" dot, drawn over the map without needing a bitmap icon. */
private class LocationOverlay(context: Context) : Overlay() {
    private val density = context.resources.displayMetrics.density
    private val accuracyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x332F7DF6 }
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x55000000 }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF2F7DF6.toInt() }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 3f * density
    }

    var location: Location? = null

    override fun draw(canvas: Canvas, projection: Projection) {
        val location = location ?: return
        val point = projection.toPixels(GeoPoint(location.latitude, location.longitude), null)
        val x = point.x.toFloat()
        val y = point.y.toFloat()
        if (location.hasAccuracy() && location.accuracy > 0f) {
            val limit = canvas.width.coerceAtLeast(canvas.height) * 0.5f
            val accuracy = projection.metersToPixels(location.accuracy).coerceAtMost(limit)
            if (accuracy.isFinite() && accuracy > 0f) canvas.drawCircle(x, y, accuracy, accuracyPaint)
        }
        canvas.drawCircle(x, y, 11f * density, shadowPaint)
        canvas.drawCircle(x, y, 8.5f * density, ringPaint)
        canvas.drawCircle(x, y, 5.5f * density, dotPaint)
    }
}

/** OpenStreetMap asks every map to say where its data came from. */
private class AttributionOverlay(
    context: Context,
    private val visibleArea: () -> Rect?,
) : Overlay() {
    private val density = context.resources.displayMetrics.density
    private val text = context.getString(R.string.map_attribution)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 11f * density
        textAlign = Paint.Align.LEFT
    }
    private val backgroundPaint = Paint().apply { color = 0x99000000.toInt() }

    override fun draw(canvas: Canvas, projection: Projection) {
        // Stay inside the part of the screen the car's own UI does not cover.
        val area = visibleArea()?.takeIf { !it.isEmpty }
        val margin = 6f * density
        val pad = 4f * density
        val baseline = (area?.bottom ?: canvas.height) - margin - pad - textPaint.descent()
        val left = (area?.left ?: 0) + margin
        val right = left + textPaint.measureText(text) + 2 * pad
        val top = baseline + textPaint.ascent() - pad
        val bottom = baseline + textPaint.descent() + pad
        val radius = 3f * density
        canvas.drawRoundRect(left, top, right, bottom, radius, radius, backgroundPaint)
        canvas.drawText(text, left + pad, baseline, textPaint)
    }
}

/** Small sums used for gestures, separate so they can be unit tested without a car or a map. */
internal object MapMath {
    /** Zoom levels to change for a pinch or double-tap scale factor; 0 when it is unusable. */
    fun zoomDelta(scaleFactor: Float): Double =
        if (!scaleFactor.isFinite() || scaleFactor <= 0f) 0.0 else log2(scaleFactor.toDouble())

    fun clampZoom(current: Double, delta: Double, min: Double, max: Double): Double =
        (current + delta).coerceIn(min, max)

    /** Great-circle distance in meters, for working out speed when a provider gives no speed. */
    fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
        return 2 * EARTH_RADIUS_METERS * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }

    private const val EARTH_RADIUS_METERS = 6_371_000.0
}
