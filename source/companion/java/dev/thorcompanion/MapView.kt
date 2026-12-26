package dev.thorcompanion

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.util.Log
import android.view.Choreographer
import android.view.View
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin

/**
 * ULTRAKILL-inspired palette and type: black, blood red, hard pixel edges, blocky monospace caps.
 * Inspired by the game's look, not extracted from its assets.
 */
object Look {
    // Quake-ish: rust, brown, torch orange, blood red on near-black.
    val BLACK = 0xFF0B0504.toInt()
    val RED = 0xFFE02010.toInt()
    val EDGE = 0xFFFF6A1A.toInt()        // lit brush edge
    val EDGE_DARK = 0xFF5C1A08.toInt()   // shaded brush edge
    val FLOOR = 0xFF4A1C0C.toInt()       // opaque brown-red brush face
    val FLOOR_B = 0xFF331208.toInt()
    val DEEP = 0xFF2B0A06.toInt()
    val INSIDE = 0xFF5A2410.toInt()      // walkable interior: clearly lighter than the black void outside
    val ORANGE = 0xFFFF8A00.toInt()
    val YELLOW = 0xFFFFD04A.toInt()
    val WHITE = 0xFFF2E6D0.toInt()       // bone, not pure white
    val BONE_DIM = 0xFFA89880.toInt()

    /** The game's own font (VCR OSD Mono, pulled from its assets); monospace fallback if it can't load. */
    @Volatile var FONT: Typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    private var loaded = false
    fun load(c: Context) {
        if (loaded) return
        loaded = true
        try { FONT = Typeface.createFromAsset(c.assets, "vcr_osd_mono.ttf") } catch (e: Exception) { Log.w("ThorLink", "font: $e") }
    }
}

/**
 * Top-down map, drawn on a vsync loop (Choreographer) so it renders at the display's refresh rate
 * no matter how often the game sends data (~30 Hz): between updates the position and heading are
 * extrapolated from the last two samples and eased toward the target.
 *
 * World coordinates are the game's (x, z); +z is "up" when north-up.
 */
class MapView(context: Context) : View(context), Choreographer.FrameCallback {

    var rotateWithPlayer = true
    /** 1.0 ~ 80 world units across the shorter screen side. */
    var zoom = 1.0f
    var showFps = false

    // ---- data from the game ----
    private var cur: Snapshot? = null
    private var curAtNs = 0L
    private var vx = 0f; private var vz = 0f; private var yawRate = 0f

    // ---- interpolation buffer ----
    private val RING = 8
    private val DELAY_NS = 10_000_000L
    private val bufT = LongArray(RING); private val bufX = FloatArray(RING)
    private val bufZ = FloatArray(RING); private val bufY = FloatArray(RING)
    private var bufN = 0; private var bufI = 0
    private var lastYawU = 0f; private var lastYawRaw = 0f

    // ---- what is drawn (interpolated) ----
    private var dx = 0f; private var dz = 0f; private var dyaw = 0f
    private var haveDisp = false

    // ---- map bitmap ----
    private var mapBmp: Bitmap? = null
    private var mapMinX = 0f; private var mapMinZ = 0f
    private var ppu = 1f
    private var mapLevel = ""

    // ---- trail ring buffer (x,z pairs) ----
    private val trailMax = 600
    private val trail = FloatArray(trailMax * 2)
    private var trailN = 0; private var trailHead = 0
    private val lineBuf = FloatArray(trailMax * 4)
    private var trailLevel = ""

    // ---- frame timing ----
    private var running = false
    private var lastFrameNs = 0L
    private var fpsStartNs = 0L; private var fpsFrames = 0; private var worstMs = 0f
    private var fpsText = ""

    // Pixel look: no anti-aliasing, no bitmap filtering.
    private fun px(color: Int, style: Paint.Style = Paint.Style.FILL, w: Float = 1f) =
        Paint().apply { isAntiAlias = false; isFilterBitmap = false; this.color = color; this.style = style; strokeWidth = w }

    @Suppress("unused") private val fontInit = Look.load(context) // before any paint grabs the typeface

    // Stroke widths are in screen px, but the scene is drawn at 1/3 size, so 3 = one chunky "pixel".
    private val bmpPaint = px(Color.WHITE)
    private val ringPaint = px(Look.DEEP, Paint.Style.STROKE, 3f)
    private val gridPaint = px(0xFF1A0804.toInt(), Paint.Style.STROKE, 3f)
    private val trailOld = px(0x66E02010, Paint.Style.STROKE, 3f)
    private val trailNew = px(0xCCFF6A1A.toInt(), Paint.Style.STROKE, 3f)
    private val enemyFill = px(Look.YELLOW)
    private val enemyDark = px(Look.ORANGE)
    private val enemyCore = px(Look.RED)
    private val conePaint = px(0x40E02010)
    private val playerFill = px(Look.WHITE)
    private val playerEdge = px(Look.BLACK, Paint.Style.STROKE, 3f)
    private val text = Paint().apply { isAntiAlias = false; typeface = Look.FONT; color = Look.RED }
    private val scan = Paint().apply {
        val b = Bitmap.createBitmap(1, 3, Bitmap.Config.ARGB_8888)
        b.setPixel(0, 0, Color.TRANSPARENT); b.setPixel(0, 1, Color.TRANSPARENT); b.setPixel(0, 2, 0x38000000)
        shader = BitmapShader(b, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    }
    private val arrow = Path()
    private val diamond = Path()
    private val oval = RectF()

    // ---- hell: embers, vignette, pentagram ----
    private val emberN = 12
    private val ex = FloatArray(emberN); private val ey = FloatArray(emberN)
    private val es = FloatArray(emberN); private val ep = FloatArray(emberN)
    private var embersReady = false
    private val emberPaint = px(Look.ORANGE)
    private val vignette = Paint()
    private val penta = px(0x80B01010.toInt(), Paint.Style.STROKE, 3f)
    private val pentaPath = Path()
    private var spin = 0f

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        vignette.shader = android.graphics.RadialGradient(
            w / 2f, h / 2f, max(w, h) * 0.62f,
            intArrayOf(0x00000000, 0x00000000, 0xCC5A0000.toInt(), 0xFF140000.toInt()),
            floatArrayOf(0f, 0.45f, 0.8f, 1f), Shader.TileMode.CLAMP)
        embersReady = false
    }

    private fun stepEmbers(dt: Float) {
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0f) return
        if (!embersReady) {
            for (i in 0 until emberN) { ex[i] = (Math.random() * w).toFloat(); ey[i] = (Math.random() * h).toFloat(); es[i] = 20f + (Math.random() * 60).toFloat(); ep[i] = (Math.random() * 6.28).toFloat() }
            embersReady = true
        }
        for (i in 0 until emberN) {
            ey[i] -= es[i] * dt * (h / 1000f) * 2.2f
            ep[i] += dt * 2f
            ex[i] += sin(ep[i]) * 18f * dt
            if (ey[i] < -6f) { ey[i] = h + 6f; ex[i] = (Math.random() * w).toFloat() }
        }
    }

    private fun drawPentagram(c: Canvas, cx: Float, cy: Float, r: Float, rotDeg: Float) {
        pentaPath.rewind()
        for (k in 0 until 5) {
            val a = Math.toRadians((rotDeg + k * 144f - 90f).toDouble())
            val x = cx + r * cos(a).toFloat(); val y = cy + r * sin(a).toFloat()
            if (k == 0) pentaPath.moveTo(x, y) else pentaPath.lineTo(x, y)
        }
        pentaPath.close()
        c.drawCircle(cx, cy, r, penta)
        c.drawPath(pentaPath, penta)
    }

    init { setBackgroundColor(Look.BLACK) }

    // ------------------------------------------------------------------ lifecycle

    override fun onAttachedToWindow() { super.onAttachedToWindow(); start() }
    override fun onDetachedFromWindow() { stop(); super.onDetachedFromWindow() }
    override fun onWindowVisibilityChanged(v: Int) {
        super.onWindowVisibilityChanged(v)
        if (v == VISIBLE) start() else stop()
    }

    private fun start() {
        if (running) return
        running = true; lastFrameNs = 0L; fpsStartNs = 0L
        Choreographer.getInstance().postFrameCallback(this)
    }

    private fun stop() { running = false; Choreographer.getInstance().removeFrameCallback(this) }

    // ------------------------------------------------------------------ data in

    private fun angDiff(from: Float, to: Float): Float {
        var d = (to - from) % 360f
        if (d > 180f) d -= 360f
        if (d < -180f) d += 360f
        return d
    }

    fun setSnapshot(s: Snapshot) {
        val now = SystemClock.elapsedRealtimeNanos()
        val p = cur
        if (p != null && p.level == s.level && hypot(s.x - p.x, s.z - p.z) < 25f) {
            val dt = ((now - curAtNs) / 1e9f).coerceIn(0.005f, 0.2f)
            // Light smoothing: message arrival times are jittery.
            vx = 0.5f * vx + 0.5f * ((s.x - p.x) / dt).coerceIn(-200f, 200f)
            vz = 0.5f * vz + 0.5f * ((s.z - p.z) / dt).coerceIn(-200f, 200f)
            yawRate = 0.5f * yawRate + 0.5f * (angDiff(p.yaw, s.yaw) / dt).coerceIn(-900f, 900f)
        } else {
            vx = 0f; vz = 0f; yawRate = 0f; haveDisp = false // new level or teleport: snap
            bufN = 0
        }
        if (s.level != trailLevel) { trailN = 0; trailHead = 0; trailLevel = s.level }
        addTrail(s.x, s.z)
        // Sample buffer for interpolation. Heading is stored "unwrapped" (continuous across the 360 seam).
        val yawU = if (bufN == 0) s.yaw else lastYawU + angDiff(lastYawRaw, s.yaw)
        lastYawU = yawU; lastYawRaw = s.yaw
        bufT[bufI] = now; bufX[bufI] = s.x; bufZ[bufI] = s.z; bufY[bufI] = yawU
        bufI = (bufI + 1) % RING; if (bufN < RING) bufN++
        cur = s; curAtNs = now
        // Changed floor (stairs, lift, fall): redraw the map for the new height.
        val md = mapData
        if (md != null && !building && md.quads.isNotEmpty() && (builtY.isNaN() || kotlin.math.abs(s.y - builtY) > 2.5f)) rebuild(md, s.y)
    }

    private fun addTrail(x: Float, z: Float) {
        if (trailN > 0) {
            val last = (trailHead + trailN - 1) % trailMax
            if (hypot(x - trail[last * 2], z - trail[last * 2 + 1]) < 1.5f) return
        }
        val idx = (trailHead + trailN) % trailMax
        trail[idx * 2] = x; trail[idx * 2 + 1] = z
        if (trailN < trailMax) trailN++ else trailHead = (trailHead + 1) % trailMax
    }

    private var mapData: MapData? = null
    private var builtY = Float.NaN
    private var building = false

    fun setMap(m: MapData) {
        mapLevel = m.level
        mapData = m
        if (m.isEmpty) { mapBmp = null; return }
        rebuild(m, cur?.y ?: 0f)
    }

    /** Draw the level as the player's own floor: what is walkable at their height plus the walls on it. */
    private fun rebuild(m: MapData, py: Float) {
        building = true; builtY = py
        thread(isDaemon = true, name = "map-render") {
            val w = max(1f, m.maxX - m.minX); val h = max(1f, m.maxZ - m.minZ)
            // Chunky on purpose: ~3 px per world unit reads as pixel art when magnified.
            val p = minOf(3f, 2048f / w, 2048f / h)
            val bmp = Bitmap.createBitmap((w * p).toInt().coerceAtLeast(1), (h * p).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            // Mask first: every footprint filled solid (small props skipped), so boxes merge into rooms/halls.
            val fill = px(Color.WHITE)
            val qd = m.quads
            val qp = Path()
            var qi = 0
            while (qi + 9 < qd.size) {
                val y0 = qd[qi + 8]; val y1 = qd[qi + 9]
                val floor = y1 > py - 4f && y1 < py + 1f             // a surface to stand on, about at foot level
                val wall = y0 < py + 0.5f && y1 > py + 1f             // something solid across body height
                if (floor || wall) {
                    val xs = floatArrayOf(qd[qi], qd[qi + 2], qd[qi + 4], qd[qi + 6]); val zs = floatArrayOf(qd[qi + 1], qd[qi + 3], qd[qi + 5], qd[qi + 7])
                    val bw = xs.max() - xs.min(); val bd = zs.max() - zs.min()
                    if (minOf(bw, bd) >= 1.5f || maxOf(bw, bd) >= 6f) {
                        qp.moveTo((xs[0] - m.minX) * p, (zs[0] - m.minZ) * p)
                        for (k in 1..3) qp.lineTo((xs[k] - m.minX) * p, (zs[k] - m.minZ) * p)
                        qp.close()
                    }
                }
                qi += 10
            }
            if (!qp.isEmpty) c.drawPath(qp, fill)
            val r = m.rects
            var i = 0
            while (i + 3 < r.size) {
                val rw = r[i + 2] - r[i]; val rd = r[i + 3] - r[i + 1]
                if (minOf(rw, rd) >= 2f || maxOf(rw, rd) >= 8f) {
                    c.drawRect((r[i] - m.minX) * p, (r[i + 1] - m.minZ) * p, (r[i + 2] - m.minX) * p, (r[i + 3] - m.minZ) * p, fill)
                }
                i += 4
            }
            val path = Path(); val idx = m.indices; val v = m.verts
            i = 0
            while (i + 2 < idx.size) {
                val a = idx[i] * 2; val b = idx[i + 1] * 2; val d = idx[i + 2] * 2
                if (a + 1 < v.size && b + 1 < v.size && d + 1 < v.size) {
                    path.moveTo((v[a] - m.minX) * p, (v[a + 1] - m.minZ) * p)
                    path.lineTo((v[b] - m.minX) * p, (v[b + 1] - m.minZ) * p)
                    path.lineTo((v[d] - m.minX) * p, (v[d + 1] - m.minZ) * p)
                    path.close()
                }
                i += 3
            }
            if (!path.isEmpty) c.drawPath(path, fill)

            // Keep only the outline of the merged shapes (one pixel wide) + a barely-there fill inside.
            val bw = bmp.width; val bh = bmp.height
            val px = IntArray(bw * bh); bmp.getPixels(px, 0, bw, 0, 0, bw, bh)
            val out = IntArray(bw * bh)
            for (y in 0 until bh) for (x in 0 until bw) {
                val k = y * bw + x
                if (px[k] ushr 24 == 0) continue
                val edge = x == 0 || y == 0 || x == bw - 1 || y == bh - 1 ||
                    px[k - 1] ushr 24 == 0 || px[k + 1] ushr 24 == 0 || px[k - bw] ushr 24 == 0 || px[k + bw] ushr 24 == 0
                out[k] = if (edge) Look.EDGE else Look.INSIDE
            }
            bmp.setPixels(out, 0, bw, 0, 0, bw, bh)
            post { mapBmp = bmp; mapMinX = m.minX; mapMinZ = m.minZ; ppu = p; building = false }
        }
    }

    // ------------------------------------------------------------------ frame loop

    override fun doFrame(frameTimeNanos: Long) {
        if (!running) return
        Choreographer.getInstance().postFrameCallback(this)

        val dtS = if (lastFrameNs == 0L) 0.016f else ((frameTimeNanos - lastFrameNs) / 1e9f).coerceIn(0.001f, 0.1f)
        if (lastFrameNs != 0L) worstMs = max(worstMs, dtS * 1000f)
        lastFrameNs = frameTimeNanos
        spin += dtS * 6f
        stepEmbers(dtS)

        // FPS meter -> logcat (adb logcat -s ThorFps) and optional on-screen readout.
        if (fpsStartNs == 0L) { fpsStartNs = frameTimeNanos; fpsFrames = 0; worstMs = 0f }
        fpsFrames++
        val span = (frameTimeNanos - fpsStartNs) / 1e9f
        if (span >= 2f) {
            val fps = fpsFrames / span
            fpsText = "%.0f FPS".format(fps)
            Log.i("ThorFps", "map %.1f fps, worst frame %.1f ms, display %.0f Hz".format(fps, worstMs, display?.refreshRate ?: 0f))
            fpsStartNs = frameTimeNanos; fpsFrames = 0; worstMs = 0f
        }

        // Render a fixed ~55 ms in the past and interpolate between the two real samples around that moment:
        // no extrapolation (so nothing to overshoot or snap back) and no easing lag (so no rubber band).
        if (bufN > 0) {
            val rt = SystemClock.elapsedRealtimeNanos() - DELAY_NS
            val oldest = (bufI - bufN + RING) % RING
            var i = 0
            while (i < bufN - 1 && bufT[(oldest + i + 1) % RING] <= rt) i++
            // Past the newest sample (likely at a 10 ms delay): continue along the last real segment, bounded to 40 ms.
            val ahead = bufN >= 2 && i >= bufN - 1
            val a = (oldest + if (ahead) bufN - 2 else i) % RING; val b = (oldest + if (ahead) bufN - 1 else minOf(i + 1, bufN - 1)) % RING
            val span = (bufT[b] - bufT[a]).toFloat()
            val f = if (span <= 0f) 1f else ((rt - bufT[a]) / span).coerceIn(0f, if (ahead) 1f + 40_000_000f / span else 1f)
            dx = bufX[a] + (bufX[b] - bufX[a]) * f
            dz = bufZ[a] + (bufZ[b] - bufZ[a]) * f
            dyaw = bufY[a] + (bufY[b] - bufY[a]) * f
            haveDisp = true
        }
        invalidate()
    }

    // ------------------------------------------------------------------ drawing

    /** The scene is drawn at 1/PIX resolution and blown up with nearest-neighbour: software-renderer pixels. */
    private val PIX = 3
    private val SHOW_TRAIL = false // the movement trail was removed on request; flip to bring it back
    private var low: Bitmap? = null
    private var lowC: Canvas? = null
    private val blit = Paint().apply { isAntiAlias = false; isFilterBitmap = false; isDither = false }
    private val dst = RectF()
    private val plate = Paint().apply { style = Paint.Style.FILL }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val s = cur
        val u = minOf(w, h)
        val lw = (width / PIX).coerceAtLeast(1); val lh = (height / PIX).coerceAtLeast(1)
        var b = low
        if (b == null || b.width != lw || b.height != lh) { b = Bitmap.createBitmap(lw, lh, Bitmap.Config.ARGB_8888); low = b; lowC = Canvas(b) }
        val lc = lowC!!
        lc.save(); lc.scale(w.let { lw / it }, h.let { lh / it })
        drawScene(lc, w, h, s)
        lc.restore()
        dst.set(0f, 0f, w, h)
        c.drawBitmap(b, null, dst, blit)

        // Crisp text on top, in the game's own font.
        text.textSize = u * 0.04f
        if (s == null) { text.color = Look.RED; c.drawText("AWAITING SIGNAL", u * 0.04f, u * 0.08f, text) }
        else {
            val cx = w / 2f; val cy = h / 2f
            if (rotateWithPlayer) {
                val ang = Math.toRadians((-dyaw).toDouble())
                val rr = u * 0.30f // inside the tile-free middle, so the corner tiles never cover it
                text.color = Look.WHITE
                c.drawText("N", cx + (rr * sin(ang)).toFloat() - text.textSize * 0.3f, cy - (rr * cos(ang)).toFloat() + text.textSize * 0.35f, text)
            }
            val lvl = "LVL " + s.level.uppercase()
            val pos = "X%.0f Z%.0f".format(s.x, s.z)
            // Dark plate behind the readout so map lines never run through the text.
            val pw = max(text.measureText(lvl), text.measureText(pos)) / 2f + u * 0.02f
            plate.color = 0xE00B0504.toInt()
            c.drawRect(cx - pw, h - u * 0.075f - text.textSize, cx + pw, h - u * 0.012f, plate)
            text.color = Look.RED
            c.drawText(lvl, cx - text.measureText(lvl) / 2f, h - u * 0.075f, text)
            c.drawText(pos, cx - text.measureText(pos) / 2f, h - u * 0.03f, text)
            if (showFps && fpsText.isNotEmpty()) { text.color = Look.YELLOW; c.drawText(fpsText, cx - text.measureText(fpsText) / 2f, u * 0.06f, text) }
        }
        drawScan(c, w, h)
    }

    private fun drawScene(c: Canvas, w: Float, h: Float, s: Snapshot?) {
        val u = minOf(w, h)
        c.drawColor(Look.BLACK)
        if (s == null) return

        val cx = w / 2f; val cy = h / 2f
        val sc = u / (80f / zoom) // screen px per world unit
        val rot = if (rotateWithPlayer) -dyaw else 0f

        // Radar rings + slowly turning pentagram (screen space).
        for (r in intArrayOf(10, 20, 30, 40)) c.drawCircle(cx, cy, r * sc, ringPaint)

        // Lava-flicker on the level layout.
        val flick = 0.82f + 0.18f * sin(SystemClock.uptimeMillis() / 170f) * sin(SystemClock.uptimeMillis() / 410f + 1f)
        bmpPaint.alpha = (255 * flick).toInt().coerceIn(120, 255)

        c.save()
        c.translate(cx, cy); c.rotate(rot); c.scale(sc, -sc); c.translate(-dx, -dz)

        // 10-unit world grid (stroke is in world units here, so convert to one chunky pixel).
        gridPaint.strokeWidth = PIX / sc
        //
        val reach = max(w, h) / sc + 10f
        // (grid removed: outlines only)

        // Level layout.
        val bmp = mapBmp
        if (bmp != null && (mapLevel.isEmpty() || s.level == mapLevel)) {
            c.save(); c.translate(mapMinX, mapMinZ); c.scale(1f / ppu, 1f / ppu)
            c.drawBitmap(bmp, 0f, 0f, bmpPaint)
            c.restore()
        }

        // Trail: older half dim, newer half bright.
        if (SHOW_TRAIL && trailN >= 2) {
            var n = 0
            for (k in 1 until trailN) {
                val a = (trailHead + k - 1) % trailMax; val b = (trailHead + k) % trailMax
                lineBuf[n++] = trail[a * 2]; lineBuf[n++] = trail[a * 2 + 1]; lineBuf[n++] = trail[b * 2]; lineBuf[n++] = trail[b * 2 + 1]
            }
            trailOld.strokeWidth = PIX / sc; trailNew.strokeWidth = PIX / sc
            val half = (n / 8) * 4
            c.drawLines(lineBuf, 0, half, trailOld)
            c.drawLines(lineBuf, half, n - half, trailNew)
        }

        // Enemies: flat-shaded two-tone diamonds (lit half / shaded half) with a blinking core.
        val blink = (SystemClock.uptimeMillis() / 250L) % 2L == 0L
        val er = 6f / sc
        var i = 0
        while (i + 1 < s.enemies.size) {
            val ex = s.enemies[i]; val ez = s.enemies[i + 1]
            diamond.rewind(); diamond.moveTo(ex, ez + er); diamond.lineTo(ex - er, ez); diamond.lineTo(ex, ez - er); diamond.close()
            c.drawPath(diamond, enemyDark)
            diamond.rewind(); diamond.moveTo(ex, ez + er); diamond.lineTo(ex + er, ez); diamond.lineTo(ex, ez - er); diamond.close()
            c.drawPath(diamond, enemyFill)
            if (blink) c.drawRect(ex - er * 0.3f, ez - er * 0.3f, ex + er * 0.3f, ez + er * 0.3f, enemyCore)
            i += 2
        }
        c.restore()

        // View cone + player (screen space, pointing up when the map turns with the player).
        c.save(); c.translate(cx, cy)
        if (!rotateWithPlayer) c.rotate(dyaw)
        val cone = u * 0.42f
        oval.set(-cone, -cone, cone, cone)
        c.drawArc(oval, -135f, 90f, true, conePaint)
        val a = u * 0.02f
        arrow.rewind(); arrow.moveTo(0f, -a * 1.5f); arrow.lineTo(a, a); arrow.lineTo(0f, a * 0.45f); arrow.lineTo(-a, a); arrow.close()
        c.drawPath(arrow, playerFill); c.drawPath(arrow, playerEdge)
        c.restore()

        // Embers drift over everything, then the hot vignette closes in the edges.
        for (i in 0 until emberN) {
            val k = (ep[i] * 3f).toInt() and 3
            emberPaint.color = if (k == 0) Look.YELLOW else if (k == 1) Look.RED else Look.ORANGE
            val sz = 3f + (es[i] / 40f)
            c.drawRect(ex[i], ey[i], ex[i] + sz, ey[i] + sz, emberPaint)
        }
        c.drawRect(0f, 0f, w, h, vignette)
    }

    private fun drawScan(c: Canvas, w: Float, h: Float) { c.drawRect(0f, 0f, w, h, scan) }
}
