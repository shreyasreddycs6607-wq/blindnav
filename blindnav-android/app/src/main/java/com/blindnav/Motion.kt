package com.blindnav

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.atan2

/** Compass direction and steps. Steps need the "physical activity" permission. Main thread. */
class Motion(ctx: Context) : SensorEventListener {
    private val sm = ctx.getSystemService(SensorManager::class.java)
    private val rot = FloatArray(9)
    private var onHeading: (Double) -> Unit = {}
    private var onStep: (() -> Unit)? = null
    var heading = 0.0
        private set

    /** Returns false if this phone lacks a needed sensor. */
    fun start(onStep: (() -> Unit)? = null, onHeading: (Double) -> Unit = {}): Boolean {
        stop()
        this.onHeading = onHeading; this.onStep = onStep
        val compass = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) ?: return false
        sm.registerListener(this, compass, SensorManager.SENSOR_DELAY_UI)
        if (onStep != null) {
            val s = sm.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR) ?: run { stop(); return false }
            sm.registerListener(this, s, SensorManager.SENSOR_DELAY_FASTEST)
        }
        return true
    }

    fun stop() = sm.unregisterListener(this)

    override fun onSensorChanged(e: SensorEvent) {
        if (e.sensor.type == Sensor.TYPE_STEP_DETECTOR) { onStep?.invoke(); return }
        SensorManager.getRotationMatrixFromVector(rot, e.values)
        // Sum of "top edge" and "back camera" directions: right whether the phone lies flat, stands upright or is in between.
        // ponytail: magnetic north, not true north. The difference is about 1 degree in India; add GeomagneticField elsewhere.
        heading = (Math.toDegrees(atan2((rot[1] - rot[2]).toDouble(), (rot[4] - rot[5]).toDouble())) + 360) % 360
        onHeading(heading)
    }

    override fun onAccuracyChanged(s: Sensor?, a: Int) {}

    /** One reading of the light sensor; null if there is none or it stays silent. */
    fun lux(cb: (Float?) -> Unit) {
        val s = sm.getDefaultSensor(Sensor.TYPE_LIGHT) ?: return cb(null)
        var done = false
        val l = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) = finish(e.values[0])
            override fun onAccuracyChanged(s: Sensor?, a: Int) {}
            fun finish(v: Float?) { if (!done) { done = true; sm.unregisterListener(this); cb(v) } }
        }
        sm.registerListener(l, s, SensorManager.SENSOR_DELAY_UI)
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ l.finish(null) }, 2000)
    }
}
