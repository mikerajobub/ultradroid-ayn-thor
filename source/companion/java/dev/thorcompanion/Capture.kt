package dev.thorcompanion

import android.app.Activity
import android.app.AlertDialog
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.view.MotionEvent
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject

/**
 * FALLBACK path: copy cropped pieces of the top screen to the bottom screen via MediaProjection.
 * It can only DUPLICATE (the original stays on the top screen) and cannot build a real map.
 * Prefer the in-game mod (docs/PROTOCOL.md) when available.
 */
data class Region(
    val id: String, val name: String,
    /** Source crop on the captured frame, as fractions. */
    val src: RectF,
    /** Placement on the bottom screen, as fractions (left, top, right, bottom). */
    val dest: RectF,
    var enabled: Boolean = true,
)

object RegionStore {
    fun load(store: Store): MutableList<Region> {
        val out = mutableListOf<Region>()
        for (o in runCatching { JSONArray(store.regionsJson).toList() }.getOrDefault(emptyList())) {
            fun r(k: String) = o.getJSONArray(k).let { RectF(it.getDouble(0).toFloat(), it.getDouble(1).toFloat(), it.getDouble(2).toFloat(), it.getDouble(3).toFloat()) }
            out += Region(o.getString("id"), o.getString("name"), r("src"), r("dest"), o.optBoolean("enabled", true))
        }
        return out
    }

    fun save(store: Store, regions: List<Region>) {
        val a = JSONArray()
        regions.forEach {
            fun j(r: RectF) = JSONArray().put(r.left).put(r.top).put(r.right).put(r.bottom)
            a.put(JSONObject().put("id", it.id).put("name", it.name).put("src", j(it.src)).put("dest", j(it.dest)).put("enabled", it.enabled))
        }
        store.regionsJson = a.toString()
    }
}

object CaptureHub {
    interface Listener { fun onFrame(frame: Bitmap) }
    private val main = Handler(Looper.getMainLooper())
    private val listeners = java.util.concurrent.CopyOnWriteArrayList<Listener>()
    @Volatile var frame: Bitmap? = null; private set
    @Volatile var active = false

    fun add(l: Listener) { listeners += l }
    fun remove(l: Listener) { listeners -= l }
    fun post(b: Bitmap) { frame = b; main.post { listeners.forEach { it.onFrame(b) } } }
}

class CaptureService : Service() {
    private var projection: MediaProjection? = null
    private var vd: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var lastMs = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopSelf(); return START_NOT_STICKY }
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("cap", "Screen capture", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "cap").setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("Thor Companion").setContentText("Capturing the top screen for the bottom screen").setOngoing(true).build()
        startForeground(2, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)

        val code = intent?.getIntExtra(EXTRA_CODE, 0) ?: 0
        @Suppress("DEPRECATION")
        val data: Intent? = intent?.getParcelableExtra(EXTRA_DATA)
        if (data == null || code != Activity.RESULT_OK) { stopSelf(); return START_NOT_STICKY }

        val mpm = getSystemService(MediaProjectionManager::class.java)
        val p = mpm.getMediaProjection(code, data) ?: run { stopSelf(); return START_NOT_STICKY }
        projection = p
        p.registerCallback(object : MediaProjection.Callback() { override fun onStop() { stopSelf() } }, Handler(Looper.getMainLooper()))

        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        (getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).getDisplay(0).getRealMetrics(dm)
        val scale = 0.5f
        val w = (dm.widthPixels * scale).toInt().coerceAtLeast(2)
        val h = (dm.heightPixels * scale).toInt().coerceAtLeast(2)
        val r = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        reader = r
        vd = p.createVirtualDisplay("thor-capture", w, h, dm.densityDpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            r.surface, null, null)
        r.setOnImageAvailableListener({ rd ->
            val img = rd.acquireLatestImage() ?: return@setOnImageAvailableListener
            try {
                val now = System.currentTimeMillis()
                if (now - lastMs < 50) return@setOnImageAvailableListener // ~20 fps cap
                lastMs = now
                val pl = img.planes[0]
                val rowPixels = pl.rowStride / pl.pixelStride
                val bmp = Bitmap.createBitmap(rowPixels, img.height, Bitmap.Config.ARGB_8888)
                bmp.copyPixelsFromBuffer(pl.buffer)
                CaptureHub.post(if (rowPixels != img.width) Bitmap.createBitmap(bmp, 0, 0, img.width, img.height) else bmp)
            } finally { img.close() }
        }, Handler(Looper.getMainLooper()))
        CaptureHub.active = true
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        CaptureHub.active = false
        vd?.release(); reader?.close(); projection?.stop()
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "dev.thorcompanion.CAPTURE_STOP"
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"
        fun start(c: Context, code: Int, data: Intent) =
            c.startForegroundService(Intent(c, CaptureService::class.java).putExtra(EXTRA_CODE, code).putExtra(EXTRA_DATA, data))
        fun stop(c: Context) = c.stopService(Intent(c, CaptureService::class.java))
    }
}

/** Draws one cropped region of the latest captured frame. */
class RegionView(context: Context, val region: Region) : View(context), CaptureHub.Listener {
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private var frame: Bitmap? = CaptureHub.frame
    override fun onAttachedToWindow() { super.onAttachedToWindow(); CaptureHub.add(this) }
    override fun onDetachedFromWindow() { CaptureHub.remove(this); super.onDetachedFromWindow() }
    override fun onFrame(frame: Bitmap) { this.frame = frame; invalidate() }
    override fun onDraw(c: Canvas) {
        val f = frame ?: run { c.drawColor(Color.argb(120, 40, 40, 40)); return }
        val src = Rect((region.src.left * f.width).toInt(), (region.src.top * f.height).toInt(),
            (region.src.right * f.width).toInt(), (region.src.bottom * f.height).toInt())
        if (src.width() < 1 || src.height() < 1) return
        c.drawBitmap(f, src, Rect(0, 0, width, height), paint)
    }
}

/** Draw a box on the latest captured frame to add a region. */
class RegionEditorActivity : Activity() {
    private lateinit var pick: PickView

    override fun onCreate(b: android.os.Bundle?) {
        super.onCreate(b)
        val store = Store(this)
        val frame = CaptureHub.frame
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.BLACK) }
        val ui = Ui(this, store.uiScale)
        if (frame == null) {
            root.addView(ui.text("No captured frame yet. Start 'Screen capture' on the main screen first, then come back.", 1f))
            root.addView(ui.button("Back") { finish() })
            setContentView(root); return
        }
        pick = PickView(this, frame)
        root.addView(ui.text("Drag a box around the part of the top screen to copy.", 0.9f))
        root.addView(pick, LinearLayout.LayoutParams(-1, 0, 1f))
        val row = LinearLayout(this)
        row.addView(ui.button("Cancel") { finish() }, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(ui.button("Save region") { save(store) }, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(row)
        setContentView(root)
    }

    private fun save(store: Store) {
        val r = pick.selection() ?: return
        val et = EditText(this).apply { hint = "Name (e.g. Ammo)"; textSize = 22f }
        AlertDialog.Builder(this).setTitle("Name this region").setView(et)
            .setPositiveButton("Save") { _, _ ->
                val list = RegionStore.load(store)
                val id = "r" + System.currentTimeMillis()
                list += Region(id, et.text.toString().ifBlank { "Region" }, r, RectF(0.30f, 0.30f, 0.70f, 0.55f))
                RegionStore.save(store, list); finish()
            }.setNegativeButton("Cancel", null).show()
    }

    private class PickView(c: Context, val frame: Bitmap) : View(c) {
        private var sx = 0f; private var sy = 0f; private var ex = 0f; private var ey = 0f; private var has = false
        private val box = Paint().apply { color = Color.YELLOW; style = Paint.Style.STROKE; strokeWidth = 4f }
        private val img = Rect(); private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)
        override fun onDraw(c: Canvas) {
            val s = minOf(width / frame.width.toFloat(), height / frame.height.toFloat())
            val w = (frame.width * s).toInt(); val h = (frame.height * s).toInt()
            img.set((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2)
            c.drawBitmap(frame, null, img, bmpPaint)
            if (has) c.drawRect(minOf(sx, ex), minOf(sy, ey), maxOf(sx, ex), maxOf(sy, ey), box)
        }
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { sx = e.x; sy = e.y; ex = e.x; ey = e.y; has = true }
                MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> { ex = e.x; ey = e.y }
            }
            invalidate(); return true
        }
        fun selection(): RectF? {
            if (!has || img.width() == 0) return null
            fun fx(v: Float) = ((v - img.left) / img.width()).coerceIn(0f, 1f)
            fun fy(v: Float) = ((v - img.top) / img.height()).coerceIn(0f, 1f)
            val r = RectF(fx(minOf(sx, ex)), fy(minOf(sy, ey)), fx(maxOf(sx, ex)), fy(maxOf(sy, ey)))
            return if (r.width() > 0.01f && r.height() > 0.01f) r else null
        }
    }
}

