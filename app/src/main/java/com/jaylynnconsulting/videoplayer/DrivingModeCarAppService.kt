package com.jaylynnconsulting.videoplayer

import android.content.Intent
import android.util.Log
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.hardware.CarHardwareManager
import androidx.car.app.hardware.common.CarValue
import androidx.car.app.hardware.common.OnCarDataAvailableListener
import androidx.car.app.hardware.info.Speed
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Template
import androidx.car.app.validation.HostValidator
import androidx.core.content.ContextCompat

/**
 * Minimal Car App entry point whose only job is to read vehicle speed
 * and tell [CustomAutoService] whether the car is moving.
 */
class DrivingModeCarAppService : CarAppService() {

    private var loggedSpeedCallback = false

    override fun createHostValidator(): HostValidator =
        HostValidator.ALLOW_ALL_HOSTS_VALIDATOR

    override fun onCreateSession(): Session = object : Session() {
        override fun onCreateScreen(intent: Intent): Screen {
            Log.i(TAG, "Car app session created; registering vehicle speed listener")
            startSpeedListener(carContext)
            return object : Screen(carContext) {
                override fun onGetTemplate(): Template =
                    MessageTemplate.Builder(" ")
                        .setTitle(" ")
                        .build()
            }
        }
    }

    private fun startSpeedListener(carContext: CarContext) {
        val carInfo = carContext.getCarService(CarHardwareManager::class.java).carInfo

        val listener = OnCarDataAvailableListener<Speed> { speed ->
            val rawValue = speed.rawSpeedMetersPerSecond
            val isMoving = rawValue.status == CarValue.STATUS_SUCCESS &&
                (rawValue.value ?: 0f) > 0.5f
            if (!loggedSpeedCallback) {
                Log.i(TAG, "First vehicle speed callback: status=${rawValue.status}, speed=${rawValue.value} m/s")
                loggedSpeedCallback = true
            }
            CustomAutoService.instance?.setDrivingMode(isMoving)
        }

        carInfo.addSpeedListener(ContextCompat.getMainExecutor(carContext), listener)
    }

    companion object {
        private const val TAG = "DrivingModeCarApp"
    }
}
