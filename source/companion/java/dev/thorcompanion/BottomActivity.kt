package dev.thorcompanion

import android.app.Activity
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.RectF
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.view.Display
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets

/** Finds and launches onto the Thor's bottom display. */
object BottomScreen {
    /** Any display that is not the default one; the largest if there are several. */
    fun findDisplay(c: Context): Display? =
        c.getSystemService(DisplayManager::class.java).displays
            .filter { it.displayId != Display.DEFAULT_DISPLAY }
            .maxByOrNull { it.mode.physicalWidth * it.mode.physicalHeight }

    fun describe(c: Context): String {
        val ds = c.getSystemService(DisplayManager::class.java).displays
        return ds.joinToString("\n") { "id ${it.displayId}: ${it.name} ${it.mode.physicalWidth}x${it.mode.physicalHeight}" }
    }

    /**
     * Shows the bottom-screen content as a window owned by the game itself (a Presentation), not as a second
     * activity: an activity on the other display steals input focus and makes the game's audio pause.
     * Returns an error message, or null on success.
     */
    fun launch(c: Context): String? {
        val d = findDisplay(c) ?: return "No second display found. Displays:\n${describe(c)}"
        val host = (c as? Activity) ?: GameLink.currentGame() ?: return "The game window is not open yet."
        return GameLink.show(host, d)
    }
}
/**
 * Lays children out by fractional rectangles and lets the user long-press + drag a child to move it.
 * The map (movable = false) acts as a fixed background.
 */
class WidgetHost(context: Context) : ViewGroup(context) {
    class Slot(val view: View, val rect: RectF, val movable: Boolean, val onMoved: () -> Unit)

    private val slots = mutableListOf<Slot>()
    private var dragging: Slot? = null
    private var downX = 0f; private var downY = 0f
    private var startRect = RectF()
    private var longPress: Runnable? = null

    fun add(s: Slot) { slots += s; addView(s.view) }
    fun clear() { slots.clear(); removeAllViews() }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l; val h = b - t
        for (s in slots) {
            s.view.measure(MeasureSpec.makeMeasureSpec((s.rect.width() * w).toInt().coerceAtLeast(1), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec((s.rect.height() * h).toInt().coerceAtLeast(1), MeasureSpec.EXACTLY))
            s.view.layout((s.rect.left * w).toInt(), (s.rect.top * h).toInt(), (s.rect.right * w).toInt(), (s.rect.bottom * h).toInt())
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y
                val hit = slots.lastOrNull { it.movable && it.view.visibility == VISIBLE &&
                    e.x >= it.view.left && e.x <= it.view.right && e.y >= it.view.top && e.y <= it.view.bottom }
                if (hit != null) {
                    startRect = RectF(hit.rect)
                    longPress = Runnable { dragging = hit; hit.view.alpha = 0.7f; performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS) }
                    postDelayed(longPress, 350)
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val d = dragging
                if (d == null) {
                    if (Math.hypot((e.x - downX).toDouble(), (e.y - downY).toDouble()) > 24) removeCallbacks(longPress)
                } else if (width > 0 && height > 0) {
                    val dx = (e.x - downX) / width; val dy = (e.y - downY) / height
                    val w = startRect.width(); val h = startRect.height()
                    val nl = (startRect.left + dx).coerceIn(0f, 1f - w); val nt = (startRect.top + dy).coerceIn(0f, 1f - h)
                    d.rect.set(nl, nt, nl + w, nt + h)
                    requestLayout()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPress)
                dragging?.let { it.view.alpha = 1f; it.onMoved() }
                dragging = null
                return true
            }
        }
        return true
    }
}

/** Full-screen content for the bottom display: pentagram placeholder, then map + HUD tiles. */
class BottomPresentation(activity: Activity, private val target: Display) : android.app.Presentation(activity, target), TelemetryHub.Listener {

    private lateinit var store: Store
    private lateinit var host: WidgetHost
    private var map: MapView? = null
    private val tiles = mutableMapOf<String, HudTileView>()
    private lateinit var placeholder: PentagramView
    private val ui = android.os.Handler(android.os.Looper.getMainLooper())
    private var lastSnapAt = 0L

    /** Show the map/HUD only while the game is in a real level and still sending data; otherwise the pentagram. */
    private fun setLive(live: Boolean) {
        host.visibility = if (live) View.VISIBLE else View.INVISIBLE
        placeholder.visibility = if (live) View.GONE else View.VISIBLE
    }

    private val staleCheck = object : Runnable {
        override fun run() {
            // No fresh data for ~1 s (loading screen, scene change, main thread busy): back to the placeholder.
            if (System.currentTimeMillis() - lastSnapAt > 1200L) setLive(false)
            ui.postDelayed(this, 400L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(context)
        host = WidgetHost(context).apply { setBackgroundColor(Color.BLACK) }
        placeholder = PentagramView(context)
        setContentView(android.widget.FrameLayout(context).apply {
            setBackgroundColor(Color.BLACK)
            addView(host, android.widget.FrameLayout.LayoutParams(-1, -1))
            addView(placeholder, android.widget.FrameLayout.LayoutParams(-1, -1))
        })
        host.visibility = View.INVISIBLE
        // Display-only: never takes input focus or touches, so the game keeps both (B / controller keys, audio).
        window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
            android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        window?.insetsController?.hide(WindowInsets.Type.systemBars())
        preferHighRefresh()
    }

    /**
     * The Thor's bottom panel offers 60 and 120 Hz modes at its native size. Ask for the fastest one
     * (>= 60 Hz always); the map loop follows whatever vsync rate the display runs at.
     */
    private fun preferHighRefresh() {
        val cur = target.mode
        val best = target.supportedModes
            .filter { it.physicalWidth == cur.physicalWidth && it.physicalHeight == cur.physicalHeight && it.refreshRate >= 59f }
            .maxByOrNull { it.refreshRate } ?: return
        window?.let { w -> w.attributes = w.attributes.apply { preferredDisplayModeId = best.modeId } }
    }

    override fun onStart() {
        super.onStart()
        rebuild()
        TelemetryHub.add(this)
        TelemetryHub.snapshot?.let { onSnapshot(it) }
        TelemetryHub.map?.let { onMap(it) }
        ui.postDelayed(staleCheck, 1000L)
    }

    override fun onStop() {
        ui.removeCallbacks(staleCheck)
        TelemetryHub.remove(this)
        super.onStop()
    }

    private fun rebuild() {
        host.clear(); tiles.clear(); map = null
        val widgets = WidgetLayout.load(store)
        for (w in widgets) {
            if (!w.enabled) continue
            val rect = RectF(w.x, w.y, w.x + w.w, w.y + w.h)
            if (w.id == "map") {
                val m = MapView(context).apply { rotateWithPlayer = store.mapRotate; zoom = store.mapZoom }
                map = m
                host.add(WidgetHost.Slot(m, rect, movable = false) {})
            } else {
                val t = HudTileView(context, w.id, w.label)
                tiles[w.id] = t
                host.add(WidgetHost.Slot(t, rect, movable = true) {
                    val all = WidgetLayout.load(store)
                    all.firstOrNull { it.id == w.id }?.let { it.x = rect.left; it.y = rect.top }
                    WidgetLayout.save(store, all)
                })
            }
        }
        // Capture fallback regions.
        if (CaptureHub.active) {
            for (r in RegionStore.load(store).filter { it.enabled }) {
                host.add(WidgetHost.Slot(RegionView(context, r), r.dest, movable = true) {
                    val all = RegionStore.load(store)
                    all.firstOrNull { it.id == r.id }?.let { it.dest.set(r.dest) }
                    RegionStore.save(store, all)
                })
            }
        }
    }

    override fun onSnapshot(s: Snapshot) {
        lastSnapAt = s.timeMs // a replayed old snapshot must not count as fresh data
        setLive(s.live && System.currentTimeMillis() - s.timeMs < 1200L)
        if (!s.live) return // nothing is fed to the map or HUD unless the player is in control of a real level
        map?.setSnapshot(s)
        tiles.values.forEach { it.update(s) }
    }

    override fun onMap(m: MapData) { map?.setMap(m) }
}