package com.example.camera

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.view.Display
import android.view.Surface
import kotlin.math.abs
import kotlin.math.atan2

/**
 * Real device horizon level sensor using TYPE_GRAVITY (with TYPE_ACCELEROMETER fallback)
 * and DisplayManager rotation remapping so the Pro level indicator stays accurate across devices.
 */
class HorizonSensorManager(
    context: Context,
    private val onAngleChanged: (angleDeg: Float, isLevel: Boolean) -> Unit,
) : SensorEventListener {

    private val appContext = context.applicationContext
    private val sensorManager = appContext.getSystemService(SensorManager::class.java)
    private val displayManager = appContext.getSystemService(DisplayManager::class.java)
    private val sensor: Sensor? =
        sensorManager?.getDefaultSensor(Sensor.TYPE_GRAVITY)
            ?: sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    private var smoothedAngle = 0f
    private var active = false

    fun start() {
        if (active || sensor == null) return
        sensorManager?.registerListener(this, sensor, SensorManager.SENSOR_DELAY_UI)
        active = true
    }

    fun stop() {
        if (!active) return
        sensorManager?.unregisterListener(this)
        active = false
    }

    override fun onSensorChanged(event: SensorEvent) {
        val rawX = event.values[0]
        val rawY = event.values[1]
        val rotation = displayManager?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0

        val (x, y) = when (rotation) {
            Surface.ROTATION_90 -> -rawY to rawX
            Surface.ROTATION_180 -> -rawX to -rawY
            Surface.ROTATION_270 -> rawY to -rawX
            else -> rawX to rawY
        }

        // Ignore readings when phone is lying completely flat
        val magnitudeXY = kotlin.math.sqrt((x * x + y * y).toDouble())
        if (magnitudeXY < 2.2) return

        // Angle relative to vertical portrait upright (-180..180, 0 when straight upright)
        val rawDeg = Math.toDegrees(atan2(x.toDouble(), y.toDouble())).toFloat()
        // Snap angle deviation relative to nearest 90° cardinal orientation
        val nearestCardinal = when {
            rawDeg in -45f..45f -> 0f
            rawDeg in 45f..135f -> 90f
            rawDeg in -135f..-45f -> -90f
            rawDeg > 135f -> 180f
            else -> -180f
        }
        val delta = rawDeg - nearestCardinal
        smoothedAngle = smoothedAngle * 0.78f + delta * 0.22f
        val isLevel = abs(smoothedAngle) < 1.2f
        onAngleChanged(smoothedAngle, isLevel)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
