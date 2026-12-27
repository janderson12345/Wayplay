package com.jaylynnconsulting.videoplayer

import android.content.Intent
import android.util.Log
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.annotations.ExperimentalCarApi
import androidx.car.app.hardware.CarHardwareManager
import androidx.car.app.hardware.common.CarValue
import androidx.car.app.hardware.common.OnCarDataAvailableListener
import androidx.car.app.hardware.info.Speed
import androidx.car.app.media.MediaPlaybackManager
import androidx.car.app.media.model.MediaPlaybackTemplate
import androidx.car.app.model.Action
import androidx.car.app.model.Header
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Template
import androidx.car.app.validation.HostValidator
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import android.support.v4.media.session.MediaSessionCompat

/**
 * Minimal Car App entry point whose only job is to read vehicle speed
 * and tell [CustomAutoService] whether the car is moving.
 */
@OptIn(markerClass = [ExperimentalCarApi::class])
class DrivingModeCarAppService : CarAppService() {
    private var speedCallbackCount = 0

    override fun createHostValidator(): HostValidator =
        if (BuildConfig.DEBUG) {
            HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
        } else {
            HostValidator.Builder(this)
                .addAllowedHosts(R.array.car_hosts_allowlist)
                .build()
        }

    override fun onCreateSession(): Session = object : Session() {
        private var playbackTokenRegistered = false

        init {
            lifecycle.addObserver(LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_CREATE) {
                    playbackTokenRegistered = registerMediaPlaybackToken(carContext)
                }
            })
        }

        override fun onCreateScreen(intent: Intent): Screen {
            Log.i(TAG, "Car app session created; registering vehicle speed listener")
            startSpeedListener(carContext)
            return object : Screen(carContext) {
                override fun onGetTemplate(): Template = if (playbackTokenRegistered) {
                    MediaPlaybackTemplate.Builder()
                        .setHeader(
                            Header.Builder()
                                .setTitle("Video Player")
                                .setStartHeaderAction(Action.APP_ICON)
                                .build(),
                        )
                        .build()
                } else {
                    MessageTemplate.Builder("Start playback on your phone to use car controls.").build()
                }
            }
        }

        override fun onNewIntent(intent: Intent) {
            super.onNewIntent(intent)
            if (intent.action == ACTION_SHOW_MEDIA_PLAYBACK) {
                Log.i(TAG, "Android Auto requested the media playback screen")
            }
        }
    }

    @Suppress("DEPRECATION") // MediaPlaybackManager still requires MediaSessionCompat.Token for Media3 sessions.
    private fun registerMediaPlaybackToken(carContext: CarContext): Boolean {
        val platformToken = CustomAutoService.instance?.platformSessionToken()
        if (platformToken == null) {
            Log.i(TAG, "Media session not available when car app session started")
            return false
        }
        return runCatching {
            val token = MediaSessionCompat.Token.fromToken(platformToken)
            (carContext.getCarService(CarContext.MEDIA_PLAYBACK_SERVICE) as MediaPlaybackManager)
                .registerMediaPlaybackToken(token)
            Log.i(TAG, "Registered Media3 session with Android Auto")
            true
        }.getOrElse {
            Log.e(TAG, "Could not register Media3 session with Android Auto", it)
            false
        }
    }

    private fun startSpeedListener(carContext: CarContext) {
        val carInfo = carContext.getCarService(CarHardwareManager::class.java).carInfo

        val listener = OnCarDataAvailableListener<Speed> { speed ->
            val rawValue = speed.rawSpeedMetersPerSecond
            val isMoving = rawValue.status == CarValue.STATUS_SUCCESS &&
                (rawValue.value ?: 0f) > 0.5f
            speedCallbackCount++
            val service = CustomAutoService.instance
            Log.i(TAG, "Vehicle speed callback #$speedCallbackCount: status=${rawValue.status}, speed=${rawValue.value} m/s, moving=$isMoving, mediaService=${service != null}")
            if (service == null) {
                Log.w(TAG, "Speed callback #$speedCallbackCount received with no CustomAutoService instance")
            } else {
                service.setDrivingMode(isMoving)
            }
        }

        try {
            Log.i(TAG, "Registering vehicle speed listener")
            carInfo.addSpeedListener(ContextCompat.getMainExecutor(carContext), listener)
            Log.i(TAG, "Vehicle speed listener registered")
        } catch (e: SecurityException) {
            Log.e(TAG, "Android Auto denied vehicle speed access", e)
        } catch (e: IllegalStateException) {
            Log.e(TAG, "Could not register vehicle speed listener", e)
        }
    }

    companion object {
        private const val TAG = "DrivingModeCarApp"
        private const val ACTION_SHOW_MEDIA_PLAYBACK = "androidx.car.app.media.action.SHOW_MEDIA_PLAYBACK"
    }
}
