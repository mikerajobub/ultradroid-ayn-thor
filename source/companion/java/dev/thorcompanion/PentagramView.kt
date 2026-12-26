package dev.thorcompanion

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.Choreographer
import android.view.View
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Placeholder shown on the bottom screen until a real level is running: a slowly spinning pentagram in the
 * same black / molten-red look as the map, with drifting embers. Runs on vsync only while visible.
 */
class PentagramView(context: Context) : View(context), Choreographer.FrameCallback {

    private var running = false
    private var last = 0L
    private var spin = 0f
    private var t = 0f

    private fun p(color: Int, style: Paint.Style, w: Float) =
        Paint().apply { isAntiAlias = false; this.color = color; this.style = style; strokeWidth = w }

    private val ring = p(Look.EDGE, Paint.Style.STROKE, 6f)
    private val ringDim = p(Look.EDGE_DARK, Paint.Style.STROKE, 4f)
    private val star = p(Look.RED, Paint.Style.STROKE, 7f)
    private val starGlow = p(0x55E02010, Paint.Style.STROKE, 20f)
    private val tick = p(Look.EDGE, Paint.Style.STROKE, 5f)
    private val ember = p(Look.ORANGE, Paint.Style.FILL, 1f)
    private val glow = Paint()
    private val vignette = Paint()
    private val path = Path()

    private val n = 28
    private val ex = FloatArray(n); private val ey = FloatArray(n); private val es = FloatArray(n); private val ep = FloatArray(n)
    private var ready = false

    init { setBackgroundColor(Look.BLACK) }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        val r = min(w, h) * 0.36f
        glow.shader = RadialGradient(w / 2f, h / 2f, r * 1.1f, intArrayOf(0x66601008, 0x00000000), floatArrayOf(0.2f, 1f), Shader.TileMode.CLAMP)
        vignette.shader = RadialGradient(w / 2f, h / 2f, max(w, h) * 0.62f,
            intArrayOf(0x00000000, 0x00000000, 0xCC5A0000.toInt(), 0xFF140000.toInt()), floatArrayOf(0f, 0.45f, 0.8f, 1f), Shader.TileMode.CLAMP)
        ready = false
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); start() }
    override fun onDetachedFromWindow() { stop(); super.onDetachedFromWindow() }
    override fun onVisibilityChanged(v: View, vis: Int) { super.onVisibilityChanged(v, vis); if (isShown) start() else stop() }

    private fun start() { if (running || !isShown) return; running = true; last = 0L; Choreographer.getInstance().postFrameCallback(this) }
    private fun stop() { running = false; Choreographer.getInstance().removeFrameCallback(this) }

    override fun doFrame(frameTimeNanos: Long) {
        if (!running) return
        Choreographer.getInstance().postFrameCallback(this)
        val dt = if (last == 0L) 0.016f else ((frameTimeNanos - last) / 1e9f).coerceIn(0.001f, 0.1f)
        last = frameTimeNanos
        spin += dt * 14f   // degrees per second
        t += dt
        val w = width.toFloat(); val h = height.toFloat()
        if (w > 0f) {
            if (!ready) {
                for (i in 0 until n) { ex[i] = (Math.random() * w).toFloat(); ey[i] = (Math.random() * h).toFloat(); es[i] = 20f + (Math.random() * 60).toFloat(); ep[i] = (Math.random() * 6.28).toFloat() }
                ready = true
            }
            for (i in 0 until n) {
                ey[i] -= es[i] * dt * (h / 1000f) * 2.2f; ep[i] += dt * 2f; ex[i] += sin(ep[i]) * 18f * dt
                if (ey[i] < -6f) { ey[i] = h + 6f; ex[i] = (Math.random() * w).toFloat() }
            }
        }
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val cx = w / 2f; val cy = h / 2f
        val r = min(w, h) * 0.36f
        c.drawColor(Look.BLACK)
        c.drawCircle(cx, cy, r * 1.1f, glow)

        // Rings, with tick marks turning the other way.
        c.drawCircle(cx, cy, r, ring)
        c.drawCircle(cx, cy, r * 0.93f, ringDim)
        for (k in 0 until 36) {
            val a = Math.toRadians((-spin * 0.6f + k * 10f).toDouble())
            val r0 = r * 1.04f; val r1 = r * (if (k % 3 == 0) 1.14f else 1.09f)
            c.drawLine(cx + (r0 * cos(a)).toFloat(), cy + (r0 * sin(a)).toFloat(), cx + (r1 * cos(a)).toFloat(), cy + (r1 * sin(a)).toFloat(), tick)
        }

        // The pentagram itself, spinning, with a soft pulsing glow pass underneath.
        path.rewind()
        for (k in 0 until 5) {
            val a = Math.toRadians((spin + k * 144f - 90f).toDouble())
            val x = cx + r * 0.93f * cos(a).toFloat(); val y = cy + r * 0.93f * sin(a).toFloat()
            if (k == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        starGlow.alpha = (0x55 * (0.7f + 0.3f * sin(t * 2.2f))).toInt()
        c.drawPath(path, starGlow)
        c.drawPath(path, star)

        for (i in 0 until n) {
            val k = (ep[i] * 3f).toInt() and 3
            ember.color = if (k == 0) Look.YELLOW else if (k == 1) Look.RED else Look.ORANGE
            val sz = 4f + es[i] / 30f
            c.drawRect(ex[i], ey[i], ex[i] + sz, ey[i] + sz, ember)
        }
        c.drawRect(0f, 0f, w, h, vignette)
    }
}
