package dev.thorcompanion

import org.json.JSONArray
import org.json.JSONObject

/**
 * One element on the bottom screen.
 *
 *  enabled && !hideOnTop  -> DUPLICATE (shown below, original stays on the top screen)
 *  enabled &&  hideOnTop  -> MOVE      (shown below, mod hides the original on the top screen)
 *
 * Position/size are fractions of the bottom screen so they survive a DPI change.
 */
data class HudWidget(
    val id: String,
    val label: String,
    /** Name the mod understands in cfg.hide, or null for widgets without an original to hide. */
    val hudKey: String?,
    var enabled: Boolean,
    var hideOnTop: Boolean,
    var x: Float, var y: Float, var w: Float, var h: Float,
)

object WidgetLayout {
    fun defaults(): List<HudWidget> = listOf(
        HudWidget("map", "Top-down map", null, true, false, 0f, 0f, 1f, 1f),
        HudWidget("speed", "Speed", "speed", true, false, 0.02f, 0.03f, 0.24f, 0.22f),
        HudWidget("weapon", "Weapon", "weapon", true, false, 0.74f, 0.03f, 0.24f, 0.22f),
        HudWidget("health", "Health", "vitals", true, false, 0.02f, 0.76f, 0.30f, 0.20f),
        HudWidget("stamina", "Stamina", "vitals", true, false, 0.68f, 0.76f, 0.30f, 0.20f),
    )

    fun load(store: Store): List<HudWidget> {
        val base = defaults()
        val saved = runCatching { JSONArray(store.widgetsJson) }.getOrNull() ?: return base
        for (o in saved.toList()) {
            val w = base.firstOrNull { it.id == o.optString("id") } ?: continue
            w.enabled = o.optBoolean("enabled", w.enabled)
            w.hideOnTop = o.optBoolean("hideOnTop", w.hideOnTop)
            w.x = o.optDouble("x", w.x.toDouble()).toFloat()
            w.y = o.optDouble("y", w.y.toDouble()).toFloat()
            w.w = o.optDouble("w", w.w.toDouble()).toFloat()
            w.h = o.optDouble("h", w.h.toDouble()).toFloat()
        }
        return base
    }

    fun save(store: Store, widgets: List<HudWidget>) {
        val a = JSONArray()
        widgets.forEach {
            a.put(JSONObject().put("id", it.id).put("enabled", it.enabled).put("hideOnTop", it.hideOnTop)
                .put("x", it.x).put("y", it.y).put("w", it.w).put("h", it.h))
        }
        store.widgetsJson = a.toString()
    }
}
