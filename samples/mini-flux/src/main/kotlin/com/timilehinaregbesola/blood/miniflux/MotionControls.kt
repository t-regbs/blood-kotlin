package com.timilehinaregbesola.blood.miniflux

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface

/** Sensor callbacks run on the main thread. Keep only the current tilt between renders. */
internal class MotionControls(
    context: Context,
    private val rotation: () -> Int,
    private val onShake: () -> Unit
) : SensorEventListener {
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val gravity = sensors?.getDefaultSensor(Sensor.TYPE_GRAVITY)
    private val linear = sensors?.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
    private val accelerometer = sensors?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    val available = gravity != null || accelerometer != null
    @Volatile var x = 0f
        private set
    @Volatile var y = 0f
        private set
    private var active = false
    private val filtered = FloatArray(3)
    private var initialized = false
    private var armed = true
    private var lastShake = 0L

    fun enable(enabled: Boolean) {
        if (enabled == active || sensors == null || !available) return
        active = enabled
        if (!enabled) {
            sensors.unregisterListener(this)
            initialized = false
            x = 0f
            y = 0f
            return
        }
        fun register(sensor: Sensor?) {
            if (sensor != null) sensors.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME)
        }
        register(gravity)
        register(linear)
        if (gravity == null || linear == null) register(accelerometer)
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (!active) return
        val v = event.values
        when (event.sensor.type) {
            Sensor.TYPE_GRAVITY -> project(v[0], v[1])
            Sensor.TYPE_LINEAR_ACCELERATION -> impulse(event.timestamp, v[0], v[1], v[2])
            Sensor.TYPE_ACCELEROMETER -> {
                for (i in filtered.indices) {
                    filtered[i] = if (initialized) .86f * filtered[i] + .14f * v[i] else v[i]
                }
                initialized = true
                if (gravity == null) project(filtered[0], filtered[1])
                if (linear == null) {
                    impulse(event.timestamp, v[0] - filtered[0], v[1] - filtered[1], v[2] - filtered[2])
                }
            }
        }
    }

    private fun project(ax: Float, ay: Float) {
        // Accelerometer reports support force. World Y increases down the screen.
        val tx = (-ax / SensorManager.GRAVITY_EARTH).coerceIn(-1f, 1f)
        val ty = (ay / SensorManager.GRAVITY_EARTH).coerceIn(-1f, 1f)
        when (rotation()) {
            Surface.ROTATION_90 -> {
                x = ty
                y = -tx
            }
            Surface.ROTATION_180 -> {
                x = -tx
                y = -ty
            }
            Surface.ROTATION_270 -> {
                x = -ty
                y = tx
            }
            else -> {
                x = tx
                y = ty
            }
        }
    }

    private fun impulse(now: Long, ax: Float, ay: Float, az: Float) {
        val strength = ax * ax + ay * ay + az * az
        if (strength < 25f) armed = true
        if (armed && strength >= 225f && now - lastShake > 850_000_000L) {
            armed = false
            lastShake = now
            onShake()
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
