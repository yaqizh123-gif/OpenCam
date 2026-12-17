package com.example.opencam

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.View
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.min

/** Garis bantu 3x3 (rule of thirds). */
class GridOverlay(ctx: Context) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(120, 255, 255, 255)
        strokeWidth = resources.displayMetrics.density
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        for (i in 1..2) {
            c.drawLine(w * i / 3f, 0f, w * i / 3f, h, p)
            c.drawLine(0f, h * i / 3f, w, h * i / 3f, p)
        }
    }
}

/** Vinyet untuk pratinjau filter (Dramatic, Noir, dst). */
class VignetteOverlay(ctx: Context) : View(ctx) {
    var strength: Float = 0f
        set(v) {
            field = v
            invalidate()
        }
    private val p = Paint()

    override fun onDraw(c: Canvas) {
        if (strength <= 0f) return
        val cx = width / 2f
        val cy = height / 2f
        p.shader = RadialGradient(
            cx, cy, hypot(cx, cy),
            intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, Color.argb((255 * strength).toInt(), 0, 0, 0)),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), p)
    }
}

/** Indikator level (waterpass) berbasis akselerometer. */
class LevelOverlay(ctx: Context) : View(ctx), SensorEventListener {
    private val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val acc: Sensor? = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val d = resources.displayMetrics.density
    private var angle = 0f
    private var flat = false
    private var ax = 0f
    private var ay = 0f

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * d
        strokeCap = Paint.Cap.ROUND
    }

    val isAvailable: Boolean get() = acc != null

    fun start() {
        acc?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
    }

    fun stop() {
        sm.unregisterListener(this)
    }

    override fun onSensorChanged(e: SensorEvent) {
        val x = e.values[0]
        val y = e.values[1]
        val z = e.values[2]
        flat = abs(z) > 8.5f
        ax = x
        ay = y
        var a = Math.toDegrees(atan2(x.toDouble(), y.toDouble())).toFloat()
        while (a > 45f) a -= 90f
        while (a < -45f) a += 90f
        angle = a
        invalidate()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onDraw(c: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        if (flat) {
            val ok = abs(ax) < 0.3f && abs(ay) < 0.3f
            paint.color = if (ok) 0xFFFFD60A.toInt() else Color.WHITE
            c.drawLine(cx - 18 * d, cy, cx + 18 * d, cy, paint)
            c.drawLine(cx, cy - 18 * d, cx, cy + 18 * d, paint)
            val ox = (-ax * 12f * d).coerceIn(-60 * d, 60 * d)
            val oy = (ay * 12f * d).coerceIn(-60 * d, 60 * d)
            c.drawCircle(cx + ox, cy + oy, 14 * d, paint)
        } else {
            val ok = abs(angle) < 1f
            paint.color = if (ok) 0xFFFFD60A.toInt() else Color.WHITE
            val half = if (ok) 60 * d else 40 * d
            c.save()
            c.rotate(angle, cx, cy)
            c.drawLine(cx - half, cy, cx + half, cy, paint)
            c.restore()
            if (ok) {
                // garis tetap di kiri-kanan saat sudah rata
                c.drawLine(cx - 100 * d, cy, cx - 70 * d, cy, paint)
                c.drawLine(cx + 70 * d, cy, cx + 100 * d, cy, paint)
            }
        }
    }
}

/** Tombol rana: cincin putih + lingkaran dalam (merah saat video / merekam). */
class ShutterView(ctx: Context) : View(ctx) {
    private val d = resources.displayMetrics.density
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.WHITE
        strokeWidth = 4f * d
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    var video: Boolean = false
        set(v) { field = v; invalidate() }
    var recording: Boolean = false
        set(v) { field = v; invalidate() }

    override fun onDraw(c: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = min(width, height) / 2f - 2f * d
        c.drawCircle(cx, cy, r, ring)
        fill.color = if (video) 0xFFFF3B30.toInt() else Color.WHITE
        if (recording) {
            val s = r * 0.5f
            rect.set(cx - s, cy - s, cx + s, cy + s)
            c.drawRoundRect(rect, 8f * d, 8f * d, fill)
        } else {
            c.drawCircle(cx, cy, r - 8f * d, fill)
        }
    }
}
