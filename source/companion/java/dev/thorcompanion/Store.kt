package dev.thorcompanion

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/** All persisted settings in one place (plain SharedPreferences, JSON for structured values). */
class Store(context: Context) {
    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences("thor", Context.MODE_PRIVATE)

    // ---- Display tweaks -------------------------------------------------
    /** Navigation buttons are OFF by default (the whole point of item 1). */
    var hideNavButtons: Boolean
        get() = sp.getBoolean("hideNav", true)
        set(v) = sp.edit().putBoolean("hideNav", v).apply()

    var fontScale: Float
        get() = sp.getFloat("fontScale", 1.0f)
        set(v) = sp.edit().putFloat("fontScale", v).apply()

    /** 0 = leave the system density alone. */
    var densityDpi: Int
        get() = sp.getInt("density", 0)
        set(v) = sp.edit().putInt("density", v).apply()

    var applyOnBoot: Boolean
        get() = sp.getBoolean("applyOnBoot", true)
        set(v) = sp.edit().putBoolean("applyOnBoot", v).apply()

    /** Nav-bar setting actually used on this device (chosen via the probe, see SystemTweaks). */
    var navSpec: String
        get() = sp.getString("navSpec", "") ?: ""
        set(v) = sp.edit().putString("navSpec", v).apply()

    // ---- In-app text size (large-text UI) --------------------------------
    var uiScale: Float
        get() = sp.getFloat("uiScale", 1.4f)
        set(v) = sp.edit().putFloat("uiScale", v).apply()

    // ---- Remapping --------------------------------------------------------
    /** { "<profile>": { "<keycode>": <target keycode> | -1 (disabled) } }, profile = "global" or a package name. */
    var remapJson: String
        get() = sp.getString("remap", "{}") ?: "{}"
        set(v) = sp.edit().putString("remap", v).apply()

    /** Package of the game the per-game profile is edited for. */
    var gamePackage: String
        get() = sp.getString("gamePkg", GAME_PACKAGE) ?: GAME_PACKAGE
        set(v) = sp.edit().putString("gamePkg", v).apply()

    // ---- Bottom screen ------------------------------------------------------
    var widgetsJson: String
        get() = sp.getString("widgets", "") ?: ""
        set(v) = sp.edit().putString("widgets", v).apply()

    var mapRotate: Boolean
        get() = sp.getBoolean("mapRotate", true)
        set(v) = sp.edit().putBoolean("mapRotate", v).apply()

    /** Hide the whole in-game HUD canvas on the top screen (the mod turns it off, and back on in menus/pause). */
    var hideAllHud: Boolean
        get() = sp.getBoolean("hideAllHud2", false) // new key: an old test value left on during development no longer applies
        set(v) = sp.edit().putBoolean("hideAllHud2", v).apply()

    var mapZoom: Float
        get() = sp.getFloat("mapZoom", 1.6f)
        set(v) = sp.edit().putFloat("mapZoom", v).apply()

    // ---- Capture fallback ---------------------------------------------------
    var regionsJson: String
        get() = sp.getString("regions", "[]") ?: "[]"
        set(v) = sp.edit().putString("regions", v).apply()

    companion object {
        const val GAME_PACKAGE = "com.aarongamingdev.ULTRAKILLF"
        const val GLOBAL = "global"
    }
}

/** Remap table: profile -> (source keycode -> target keycode, or DISABLED). */
object RemapTable {
    const val DISABLED = -1

    fun load(store: Store): MutableMap<String, MutableMap<Int, Int>> {
        val out = mutableMapOf<String, MutableMap<Int, Int>>()
        val root = runCatching { JSONObject(store.remapJson) }.getOrDefault(JSONObject())
        for (profile in root.keys()) {
            val m = mutableMapOf<Int, Int>()
            val o = root.getJSONObject(profile)
            for (k in o.keys()) m[k.toInt()] = o.getInt(k)
            out[profile] = m
        }
        return out
    }

    fun save(store: Store, table: Map<String, Map<Int, Int>>) {
        val root = JSONObject()
        for ((profile, m) in table) {
            val o = JSONObject()
            for ((k, v) in m) o.put(k.toString(), v)
            root.put(profile, o)
        }
        store.remapJson = root.toString()
    }

    /** Effective map for a package: global entries, overridden by that package's entries. */
    fun effective(store: Store, pkg: String?): Map<Int, Int> {
        val t = load(store)
        val out = mutableMapOf<Int, Int>()
        t[Store.GLOBAL]?.let { out.putAll(it) }
        if (pkg != null) t[pkg]?.let { out.putAll(it) }
        return out
    }
}

internal fun JSONArray.toList(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }
