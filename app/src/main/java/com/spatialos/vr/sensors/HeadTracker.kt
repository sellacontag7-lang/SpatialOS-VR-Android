package com.spatialos.vr.sensors

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.atan2
import kotlin.math.sqrt

class HeadTracker(context: Context) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val rotationSensor: Sensor? =
        sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            ?: sensorManager?.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
    private val gyroSensor: Sensor? = sensorManager?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private val accelSensor: Sensor? = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    val isHardwareSupported: Boolean = rotationSensor != null || gyroSensor != null

    var enabled: Boolean = true
    var sensitivity: Float = 1.0f
    var smoothing: Float = 0.25f

    private var rawYaw = 0f
    private var rawPitch = 0f
    private var rawRoll = 0f

    private var baseYaw = 0f
    private var basePitch = 0f
    private var baseRoll = 0f
    private var needsRecenter = true

    var yaw: Float = 0f
        private set
    var pitch: Float = 0f
        private set
    var roll: Float = 0f
        private set

    private val rotationMatrix = FloatArray(9)
    private val remappedMatrix = FloatArray(9)
    private val orientationAngles = FloatArray(3)
    private var lastGyroTs = 0L

    fun start() {
        val sm = sensorManager ?: return
        try {
            when {
                rotationSensor != null -> {
                    sm.registerListener(this, rotationSensor, SensorManager.SENSOR_DELAY_GAME)
                }
                gyroSensor != null -> {
                    sm.registerListener(this, gyroSensor, SensorManager.SENSOR_DELAY_GAME)
                    accelSensor?.let {
                        sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
                    }
                }
            }
        } catch (_: Throwable) {
        }
    }

    fun stop() {
        try {
            sensorManager?.unregisterListener(this)
        } catch (_: Throwable) {
        }
        lastGyroTs = 0L
    }

    fun recenter() {
        needsRecenter = true
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (!enabled) return
        try {
            when (event.sensor.type) {
                Sensor.TYPE_ROTATION_VECTOR, Sensor.TYPE_GAME_ROTATION_VECTOR -> {
                    SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                    SensorManager.remapCoordinateSystem(
                        rotationMatrix,
                        SensorManager.AXIS_Y,
                        SensorManager.AXIS_MINUS_X,
                        remappedMatrix
                    )
                    SensorManager.getOrientation(remappedMatrix, orientationAngles)
                    rawYaw = Math.toDegrees(orientationAngles[0].toDouble()).toFloat()
                    rawPitch = Math.toDegrees(orientationAngles[1].toDouble()).toFloat()
                    rawRoll = Math.toDegrees(orientationAngles[2].toDouble()).toFloat()
                }
                Sensor.TYPE_GYROSCOPE -> {
                    if (lastGyroTs != 0L) {
                        val dt = (event.timestamp - lastGyroTs) * 1e-9f
                        rawYaw -= Math.toDegrees((event.values[1] * dt).toDouble()).toFloat()
                        rawPitch += Math.toDegrees((event.values[0] * dt).toDouble()).toFloat()
                        rawRoll += Math.toDegrees((event.values[2] * dt).toDouble()).toFloat()
                    }
                    lastGyroTs = event.timestamp
                }
                Sensor.TYPE_ACCELEROMETER -> {
                    val ax = event.values[0]
                    val ay = event.values[1]
                    val az = event.values[2]
                    val accelPitch = Math.toDegrees(atan2(-ax.toDouble(), sqrt((ay * ay + az * az).toDouble()))).toFloat()
                    rawPitch = rawPitch * 0.96f + accelPitch * 0.04f
                }
            }

            if (needsRecenter) {
                baseYaw = rawYaw
                basePitch = rawPitch
                baseRoll = rawRoll
                needsRecenter = false
            }

            val targetYaw = wrapAngle(rawYaw - baseYaw) * sensitivity
            val targetPitch = ((rawPitch - basePitch) * sensitivity).coerceIn(-85f, 85f)
            val targetRoll = wrapAngle(rawRoll - baseRoll) * sensitivity

            val alpha = (1f - smoothing.coerceIn(0.05f, 0.90f))
            yaw += (targetYaw - yaw) * alpha
            pitch += (targetPitch - pitch) * alpha
            roll += (targetRoll - roll) * alpha
        } catch (_: Throwable) {
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private fun wrapAngle(angle: Float): Float {
        var a = angle % 360f
        if (a > 180f) a -= 360f
        if (a < -180f) a += 360f
        return a
    }
}
