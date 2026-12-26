package dev.thorcompanion

import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject

/**
 * Wire protocol v1 (see docs/PROTOCOL.md). Newline-delimited JSON over TCP on 127.0.0.1:47821.
 * mod -> app: hello | s (state) | map | log        app -> mod: cfg
 */
const val TELEMETRY_PORT = 47821

class Snapshot(
    val level: String,
    val x: Float, val y: Float, val z: Float,
    /** Camera yaw in degrees, Unity convention (0 = +Z, clockwise seen from above). */
    val yaw: Float,
    val speed: Float,
    val hp: Float, val hpMax: Float,
    val stamina: Float, val staminaMax: Float,
    val slot: Int, val variation: Int, val weapon: String,
    /** Flat x,z pairs. */
    val enemies: FloatArray,
    val timeMs: Long = System.currentTimeMillis(),
    /** Active Unity scene name; empty if the mod didn't say. */
    val scene: String = "Level SIM",
    /** The game says the player can currently move (not a menu, loading, cutscene, pause, death or level-end). */
    val control: Boolean = true,
) {
    /** What the bottom screen keys off: a real level AND the player in control. */
    val live: Boolean get() = inGame && control

    /** True once a real level is running: not a menu, the intro, a bootstrap/loading scene or an unknown scene. */
    val inGame: Boolean get() = scene.isNotBlank() && !scene.contains("Menu", true) &&
        !scene.equals("Intro", true) && !scene.contains("Bootstrap", true) && !scene.contains("Loading", true)

    companion object {
        fun parse(o: JSONObject): Snapshot {
            val en = o.optJSONArray("en")
            val arr = FloatArray((en?.length() ?: 0))
            for (i in arr.indices) arr[i] = en!!.getDouble(i).toFloat()
            return Snapshot(
                level = o.optString("lvl", ""),
                x = o.optDouble("x", 0.0).toFloat(), y = o.optDouble("y", 0.0).toFloat(), z = o.optDouble("z", 0.0).toFloat(),
                yaw = o.optDouble("yaw", 0.0).toFloat(), speed = o.optDouble("spd", 0.0).toFloat(),
                hp = o.optDouble("hp", 0.0).toFloat(), hpMax = o.optDouble("hpMax", 100.0).toFloat(),
                stamina = o.optDouble("stam", 0.0).toFloat(), staminaMax = o.optDouble("stamMax", 300.0).toFloat(),
                slot = o.optInt("slot", 0), variation = o.optInt("var", 0), weapon = o.optString("wpn", ""),
                enemies = arr,
                scene = o.optString("scn", ""),
                control = o.optInt("ctl", 1) != 0,
            )
        }
    }
}

/**
 * Level layout for the top-down map. Either axis-aligned rectangles [rects] (x0,z0,x1,z1 per box;
 * what the mod sends: collider footprints) or generic triangles ([verts]/[indices]).
 */
class MapData(
    val level: String,
    val verts: FloatArray = FloatArray(0),   // x,z pairs
    val indices: IntArray = IntArray(0),     // triangle vertex indices
    val rects: FloatArray = FloatArray(0),
    /** Oriented footprints, 10 floats each: 4 corners (x,z) then the collider's lowest and highest y. */
    val quads: FloatArray = FloatArray(0),
) {
    val minX: Float; val maxX: Float; val minZ: Float; val maxZ: Float

    init {
        var a = Float.MAX_VALUE; var b = -Float.MAX_VALUE; var c = Float.MAX_VALUE; var d = -Float.MAX_VALUE
        var i = 0
        while (i + 9 < quads.size) {
            for (k in 0..3) { a = minOf(a, quads[i + k * 2]); b = maxOf(b, quads[i + k * 2]); c = minOf(c, quads[i + k * 2 + 1]); d = maxOf(d, quads[i + k * 2 + 1]) }
            i += 10
        }
        i = 0
        while (i + 1 < verts.size) {
            a = minOf(a, verts[i]); b = maxOf(b, verts[i]); c = minOf(c, verts[i + 1]); d = maxOf(d, verts[i + 1]); i += 2
        }
        i = 0
        while (i + 3 < rects.size) {
            a = minOf(a, rects[i]); b = maxOf(b, rects[i + 2]); c = minOf(c, rects[i + 1]); d = maxOf(d, rects[i + 3]); i += 4
        }
        if (verts.isEmpty() && rects.isEmpty() && quads.isEmpty()) { a = 0f; b = 1f; c = 0f; d = 1f }
        minX = a; maxX = b; minZ = c; maxZ = d
    }

    val isEmpty get() = verts.isEmpty() && rects.isEmpty() && quads.isEmpty()

    companion object {
        private fun floats(a: JSONArray?) = if (a == null) FloatArray(0) else FloatArray(a.length()) { a.getDouble(it).toFloat() }

        fun parse(o: JSONObject): MapData {
            val ix = o.optJSONArray("i")
            return MapData(
                o.optString("lvl", ""),
                floats(o.optJSONArray("v")),
                if (ix == null) IntArray(0) else IntArray(ix.length()) { ix.getInt(it) },
                floats(o.optJSONArray("r")),
                floats(o.optJSONArray("q")),
            )
        }
    }
}

/** Process-wide state shared by the socket service, the simulator and the bottom-screen UI. */
object TelemetryHub {
    interface Listener {
        fun onSnapshot(s: Snapshot) {}
        fun onMap(m: MapData) {}
        fun onStatus(connected: Boolean, text: String) {}
    }

    private val main = Handler(Looper.getMainLooper())
    private val listeners = java.util.concurrent.CopyOnWriteArrayList<Listener>()

    @Volatile var snapshot: Snapshot? = null; private set
    @Volatile var map: MapData? = null; private set
    @Volatile var connected = false; private set
    @Volatile var status = "Waiting for the game mod…"; private set
    private val log = ArrayDeque<String>()

    fun add(l: Listener) { listeners += l }
    fun remove(l: Listener) { listeners -= l }

    fun recentLog(): List<String> = synchronized(log) { log.toList() }
    fun addLog(line: String) {
        android.util.Log.i("ThorLink", line) // visible with: adb logcat -s ThorLink
        synchronized(log) { log.addLast(line); while (log.size > 60) log.removeFirst() }
    }

    private var snapCount = 0
    fun post(s: Snapshot) {
        snapshot = s
        if (++snapCount % 150 == 1) // ~every 5 s at 30 Hz; adb logcat -s ThorLink
            android.util.Log.i("ThorLink", "state #$snapCount ${s.level} scene='${s.scene}' ctl=${s.control} pos=(%.1f,%.1f,%.1f) yaw=%.0f spd=%.1f hp=%.0f stam=%.0f slot=%d '%s' enemies=%d"
                .format(s.x, s.y, s.z, s.yaw, s.speed, s.hp, s.stamina, s.slot, s.weapon, s.enemies.size / 2))
        main.post { listeners.forEach { it.onSnapshot(s) } }
    }
    fun post(m: MapData) {
        map = m
        android.util.Log.i("ThorLink", "map ${m.level}: ${m.rects.size / 4} rects, ${m.quads.size / 10} quads, ${m.indices.size / 3} tris")
        main.post { listeners.forEach { it.onMap(m) } }
    }
    fun setStatus(isConnected: Boolean, text: String) {
        connected = isConnected; status = text; addLog(text)
        main.post { listeners.forEach { it.onStatus(isConnected, text) } }
    }

    /** Route one JSON line from the mod. */
    fun handleLine(line: String) {
        val o = runCatching { JSONObject(line) }.getOrNull() ?: return
        when (o.optString("t")) {
            "hello" -> setStatus(true, "Mod connected (${o.optString("build", "?")})")
            "s" -> post(Snapshot.parse(o))
            "map" -> post(MapData.parse(o))
            "log" -> addLog("mod: " + o.optString("m"))
        }
    }

    fun configMessage(store: Store, widgets: List<HudWidget>): String {
        val hide = JSONArray()
        widgets.filter { it.enabled && it.hideOnTop && it.hudKey != null }.forEach { hide.put(it.hudKey) }
        val remap = JSONArray()
        RemapTable.effective(store, store.gamePackage).forEach { (from, to) ->
            remap.put(JSONObject().put("from", from).put("to", to))
        }
        return JSONObject().put("t", "cfg").put("hide", hide).put("remap", remap).put("hudAll", store.hideAllHud).toString()
    }
}
