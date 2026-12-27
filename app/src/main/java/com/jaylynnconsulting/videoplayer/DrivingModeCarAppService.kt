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
import androidx.car.app.hardware.info.CarInfo
import androidx.car.app.hardware.info.Speed
import androidx.car.app.model.Action
import androidx.car.app.model.Header
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.ParkedOnlyOnClickListener
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.car.app.validation.HostValidator
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import android.content.pm.PackageManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver

/**
 * Minimal Car App entry point whose only job is to read vehicle speed
 * and tell [CustomAutoService] whether the car is moving.
 */
@OptIn(markerClass = [ExperimentalCarApi::class])
class DrivingModeCarAppService : CarAppService() {
    private var speedCallbackCount = 0
    private var carInfo: CarInfo? = null
    private var speedListener: OnCarDataAvailableListener<Speed>? = null
    private var carSpeedPermissionGranted = false

    override fun createHostValidator(): HostValidator =
        if (BuildConfig.DEBUG) {
            HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
        } else {
            HostValidator.Builder(this)
                .addAllowedHosts(R.array.car_hosts_allowlist)
                .build()
        }

    override fun onCreateSession(): Session = object : Session() {
        private var speedScreen: Screen? = null

        init {
            lifecycle.addObserver(LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_CREATE) {
                    Log.i(TAG, "Car service session created: host=${carContext.hostInfo?.packageName}, carApiLevel=${carContext.carAppApiLevel}")
                } else if (event == Lifecycle.Event.ON_DESTROY) {
                    stopSpeedListener()
                }
            })
        }

        override fun onCreateScreen(intent: Intent): Screen {
            Log.i(TAG, "Car app screen opened: host=${carContext.hostInfo?.packageName}, carApiLevel=${carContext.carAppApiLevel}")
            return object : Screen(carContext) {
                override fun onGetTemplate(): Template {
                    val isSubscribed = carSpeedPermissionGranted && speedListener != null
                    val message = if (isSubscribed) {
                        "Car speed permission is granted and the listener is registered."
                    } else {
                        "Grant car speed access to update the still poster while driving."
                    }
                    val row = Row.Builder()
                        .setTitle(if (isSubscribed) "Speed access active" else "Grant speed access")
                        .addText(message)
                    if (!isSubscribed) {
                        row.setOnClickListener(
                            ParkedOnlyOnClickListener.create {
                                requestSpeedPermission(carContext) {
                                    startSpeedListener(carContext)
                                    speedScreen?.invalidate()
                                }
                            },
                        )
                    }
                    val items = ItemList.Builder()
                        .addItem(row.build())
                        .addItem(
                            Row.Builder()
                                .setTitle("Return to parked playback")
                                .addText("Open the Video Player screen")
                                .setOnClickListener(
                                    ParkedOnlyOnClickListener.create {
                                        Log.i(TAG, "Opening parked playback activity from car screen")
                                        carContext.startActivity(
                                            Intent(carContext, MainActivity::class.java)
                                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                        )
                                    },
                                )
                                .build(),
                        )
                        .build()
                    return ListTemplate.Builder()
                        .setHeader(
                            Header.Builder()
                                .setTitle("Video Player")
                                .setStartHeaderAction(Action.APP_ICON)
                                .build(),
                        )
                        .setSingleList(items)
                        .build()
                }
            }.also { speedScreen = it }
        }

    }

    private fun startSpeedListener(carContext: CarContext) {
        if (speedListener != null) {
            Log.i(TAG, "Vehicle speed listener already registered")
            return
        }
        if (ContextCompat.checkSelfPermission(carContext, CAR_SPEED_PERMISSION) != PackageManager.PERMISSION_GRANTED) {
            Log.w(TAG, "Vehicle speed permission is not granted; listener not registered")
            return
        }
        val listener = OnCarDataAvailableListener<Speed> { speed ->
            val rawValue = speed.rawSpeedMetersPerSecond
            val isMoving = rawValue.status == CarValue.STATUS_SUCCESS &&
                (rawValue.value ?: 0f) > 0.5f
            speedCallbackCount++
            val service = CustomAutoService.instance
            Log.i(TAG, "Vehicle speed callback #$speedCallbackCount: status=${speedStatusName(rawValue.status)}(${rawValue.status}), speed=${rawValue.value} m/s, moving=$isMoving, mediaService=${service != null}")
            if (service == null) {
                Log.w(TAG, "Speed callback #$speedCallbackCount received with no CustomAutoService instance")
            } else {
                service.setDrivingMode(isMoving)
            }
        }

        try {
            Log.i(TAG, "Registering vehicle speed listener")
            val carInfo = carContext.getCarService(CarHardwareManager::class.java).carInfo
            carInfo.addSpeedListener(ContextCompat.getMainExecutor(carContext), listener)
            this.carInfo = carInfo
            speedListener = listener
            Log.i(TAG, "Vehicle speed listener registered")
        } catch (e: SecurityException) {
            Log.e(TAG, "Android Auto denied vehicle speed access", e)
        } catch (e: IllegalStateException) {
            Log.e(TAG, "Could not register vehicle speed listener", e)
        }
    }

    private fun requestSpeedPermission(carContext: CarContext, onGranted: () -> Unit) {
        Log.i(TAG, "Requesting car speed permission from the car host")
        carContext.requestPermissions(listOf(CAR_SPEED_PERMISSION)) { granted, rejected ->
            carSpeedPermissionGranted = CAR_SPEED_PERMISSION in granted
            Log.i(TAG, "Car speed permission result: granted=$carSpeedPermissionGranted, rejected=${CAR_SPEED_PERMISSION in rejected}")
            if (carSpeedPermissionGranted) onGranted()
        }
    }

    private fun stopSpeedListener() {
        speedListener?.let { listener -> carInfo?.removeSpeedListener(listener) }
        speedListener = null
        carInfo = null
        carSpeedPermissionGranted = false
        Log.i(TAG, "Vehicle speed listener stopped")
    }

    private fun speedStatusName(status: Int): String = when (status) {
        CarValue.STATUS_SUCCESS -> "SUCCESS"
        CarValue.STATUS_UNIMPLEMENTED -> "UNIMPLEMENTED"
        CarValue.STATUS_UNAVAILABLE -> "UNAVAILABLE"
        CarValue.STATUS_UNKNOWN -> "UNKNOWN"
        else -> "STATUS_$status"
    }

    override fun onDestroy() {
        stopSpeedListener()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "DrivingModeCarApp"
        private const val CAR_SPEED_PERMISSION = "com.google.android.gms.permission.CAR_SPEED"
    }
}
