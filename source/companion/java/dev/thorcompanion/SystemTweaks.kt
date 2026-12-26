package dev.thorcompanion

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings

/**
 * System changes WITHOUT root.
 *
 *  - WRITE_SECURE_SETTINGS (granted once over adb) -> Settings.Secure / Settings.Global writes
 *  - WRITE_SETTINGS (granted in a system screen)   -> Settings.System writes (font scale)
 *
 * Nothing here is guaranteed on every ROM: the nav-bar setting names differ, which is why [probe]
 * exists. All writes report success/failure instead of assuming.
 */
object SystemTweaks {

    /** One candidate way of hiding the navigation buttons. */
    data class NavSpec(val table: String, val key: String, val hiddenValue: Int, val shownValue: Int) {
        fun encode() = "$table:$key:$hiddenValue:$shownValue"
        companion object {
            fun decode(s: String): NavSpec? {
                val p = s.split(":")
                if (p.size != 4) return null
                return NavSpec(p[0], p[1], p[2].toIntOrNull() ?: return null, p[3].toIntOrNull() ?: return null)
            }
        }
    }

    /** Known keys, in the order they are tried. The probe tells you which exist on this device. */
    val CANDIDATES = listOf(
        NavSpec("secure", "navigation_mode", 2, 0),               // AOSP: 2 = gestural, 0 = 3-button (present on the Thor, value 2)
        NavSpec("global", "hide_nav_bar", 1, 0),                  // present on the Thor, value 1; meaning inferred, not tested
        NavSpec("secure", "navigation_bar_hint", 0, 1),            // your draft's key (hides the gesture pill on some ROMs)
        NavSpec("global", "navigation_bar_gesture_hint", 0, 1),    // seen on some OEM builds
        NavSpec("secure", "hide_navigationbar_enable", 1, 0),      // some OEM builds
    )

    fun hasSecure(c: Context) =
        c.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") == PackageManager.PERMISSION_GRANTED

    fun hasSystem(c: Context) = Settings.System.canWrite(c)

    // ---- Probe ------------------------------------------------------------------

    data class ProbeRow(val spec: NavSpec, val present: Boolean, val current: String?)

    /** Which candidate keys actually exist (have a value) on this device right now. */
    fun probe(c: Context): List<ProbeRow> = CANDIDATES.map { s ->
        val v = read(c, s.table, s.key)
        ProbeRow(s, v != null, v)
    }

    /**
     * Best effort: list setting names containing nav/gesture, by querying the settings provider.
     * Newer Android versions may refuse this; then the list is empty and the adb command from
     * [adbProbeCommand] must be used instead.
     */
    fun scanNames(c: Context): List<String> {
        val out = mutableListOf<String>()
        for ((table, uri) in listOf("secure" to Settings.Secure.CONTENT_URI, "global" to Settings.Global.CONTENT_URI,
            "system" to Settings.System.CONTENT_URI)) {
            runCatching {
                c.contentResolver.query(uri as Uri, arrayOf("name", "value"), null, null, null)?.use { cur ->
                    while (cur.moveToNext()) {
                        val name = cur.getString(0) ?: continue
                        if (Regex("nav|gestur|immersive|bar_hint", RegexOption.IGNORE_CASE).containsMatchIn(name))
                            out += "$table/$name = ${cur.getString(1)}"
                    }
                }
            }
        }
        return out
    }

    fun adbProbeCommand() =
        "adb shell \"settings list secure; settings list global; settings list system\" | findstr /i \"nav gestur\""

    // ---- Read/write helpers --------------------------------------------------------

    private fun read(c: Context, table: String, key: String): String? = runCatching {
        when (table) {
            "secure" -> Settings.Secure.getString(c.contentResolver, key)
            "global" -> Settings.Global.getString(c.contentResolver, key)
            else -> Settings.System.getString(c.contentResolver, key)
        }
    }.getOrNull()

    private fun writeInt(c: Context, table: String, key: String, v: Int): Boolean = runCatching {
        when (table) {
            "secure" -> Settings.Secure.putInt(c.contentResolver, key, v)
            "global" -> Settings.Global.putInt(c.contentResolver, key, v)
            else -> Settings.System.putInt(c.contentResolver, key, v)
        }
    }.getOrDefault(false)

    // ---- Public actions ----------------------------------------------------------------

    sealed class Result(val ok: Boolean, val message: String) {
        class Ok(m: String) : Result(true, m)
        class Fail(m: String) : Result(false, m)
    }

    fun setNavHidden(c: Context, store: Store, hidden: Boolean): Result {
        if (!hasSecure(c)) return Result.Fail("WRITE_SECURE_SETTINGS not granted. Run the adb command shown on the Setup card.")
        // An explicit choice wins; otherwise write every known key that exists on this device
        // (the Thor has both navigation_mode and hide_nav_bar).
        val specs = NavSpec.decode(store.navSpec)?.let { listOf(it) }
            ?: probe(c).filter { it.present }.map { it.spec }.take(2)
        if (specs.isEmpty()) return Result.Fail("No known navigation setting exists on this device. Use 'Scan' and set one manually.")
        val results = specs.map { it to writeInt(c, it.table, it.key, if (hidden) it.hiddenValue else it.shownValue) }
        val names = results.joinToString { "${it.first.table}/${it.first.key}" + if (it.second) "" else " (refused)" }
        return if (results.any { it.second }) Result.Ok("Wrote $names. If the bar did not change, tell me which key matters.")
        else Result.Fail("Write refused: $names")
    }

    fun setFontScale(c: Context, scale: Float): Result {
        if (!hasSystem(c)) return Result.Fail("'Modify system settings' is not allowed for this app yet.")
        val ok = runCatching { Settings.System.putFloat(c.contentResolver, Settings.System.FONT_SCALE, scale) }
            .getOrDefault(false)
        return if (ok) Result.Ok("Font scale set to ${"%.2f".format(scale)}") else Result.Fail("Font scale write refused.")
    }

    /**
     * Density: the framework stores the 'wm density' override in Settings.Secure "display_density_forced".
     * Whether the running window manager reacts to a change without a reboot is NOT verified; the
     * adb command is the reliable path ([adbDensityCommand]).
     */
    fun setDensity(c: Context, dpi: Int): Result {
        if (!hasSecure(c)) return Result.Fail("WRITE_SECURE_SETTINGS not granted. Use the adb command instead.")
        val ok = runCatching {
            if (dpi <= 0) Settings.Secure.putString(c.contentResolver, "display_density_forced", "")
            else Settings.Secure.putString(c.contentResolver, "display_density_forced", dpi.toString())
        }.getOrDefault(false)
        return if (ok) Result.Ok("Density override written. It may need a reboot, or the adb command, to take effect.")
        else Result.Fail("Density write refused.")
    }

    fun adbDensityCommand(dpi: Int) = if (dpi <= 0) "adb shell wm density reset" else "adb shell wm density $dpi"

    fun adbGrantCommand(c: Context) =
        "adb shell pm grant ${c.packageName} android.permission.WRITE_SECURE_SETTINGS"

    /** Re-apply everything the user configured (called at boot and from the Apply button). */
    fun applyAll(c: Context, store: Store): List<Result> {
        val r = mutableListOf<Result>()
        r += setNavHidden(c, store, store.hideNavButtons)
        if (hasSystem(c)) r += setFontScale(c, store.fontScale)
        if (store.densityDpi > 0) r += setDensity(c, store.densityDpi)
        return r
    }
}
