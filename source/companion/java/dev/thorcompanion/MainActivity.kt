package dev.thorcompanion

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.provider.Settings
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** Large-text, large-button settings. Rebuilt from scratch whenever a setting changes the layout. */
class MainActivity : Activity(), TelemetryHub.Listener {

    private lateinit var store: Store
    private lateinit var ui: Ui
    private lateinit var scroll: ScrollView
    private var statusView: TextView? = null
    private var logView: TextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
        scroll = ScrollView(this).apply { setBackgroundColor(Color.rgb(10, 14, 18)) }
        setContentView(scroll)
        // The mod retries every 2 s, so the listener just needs to be up whenever the app is open.
        TelemetryService.start(this)
    }

    override fun onResume() {
        super.onResume()
        TelemetryHub.add(this)
        render()
    }

    override fun onPause() { TelemetryHub.remove(this); super.onPause() }

    override fun onStatus(connected: Boolean, text: String) {
        statusView?.text = statusLine()
        logView?.text = TelemetryHub.recentLog().takeLast(8).joinToString("\n")
    }

    private fun statusLine() = (if (TelemetryHub.connected) "● " else "○ ") + TelemetryHub.status

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private fun copy(label: String, s: String) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, s)); toast("Copied")
    }

    private fun accessibilityOn(): Boolean {
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        return enabled.contains("$packageName/")
    }

    private fun render() {
        ui = Ui(this, store.uiScale)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ui.dp(16f), ui.dp(12f), ui.dp(16f), ui.dp(24f))
        }
        root.addView(ui.title("Thor Companion"))

        // ---- Setup -------------------------------------------------------------
        val secure = SystemTweaks.hasSecure(this); val sys = SystemTweaks.hasSystem(this); val acc = accessibilityOn()
        val grant = SystemTweaks.adbGrantCommand(this)
        root.addView(ui.card(
            ui.title("Setup"),
            ui.text((if (secure) "✔" else "✘") + " Secure settings (nav buttons, DPI)"),
            ui.text((if (sys) "✔" else "✘") + " Modify system settings (font size)"),
            ui.text((if (acc) "✔" else "✘") + " Button filter (accessibility)"),
            ui.text("Not rooted, so secure settings are granted once from a PC:", 0.85f),
            ui.text(grant, 0.8f),
            ui.button("Copy adb command") { copy("adb", grant) },
            ui.button("Allow modifying system settings") {
                startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, android.net.Uri.parse("package:$packageName")))
            },
            ui.button("Open accessibility settings") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
        ))

        // ---- Display -----------------------------------------------------------------
        val curDpi = resources.displayMetrics.densityDpi
        val navRows = SystemTweaks.probe(this)
        val navText = navRows.joinToString("\n") { (if (it.present) "✔ " else "– ") + "${it.spec.table}/${it.spec.key} = ${it.current ?: "(not set)"}" }
        root.addView(ui.card(
            ui.title("Display"),
            ui.toggle("Hide on-screen navigation buttons", store.hideNavButtons) {
                store.hideNavButtons = it
                toast(SystemTweaks.setNavHidden(this, store, it).message)
            },
            ui.text("Which setting this device uses:", 0.85f),
            ui.text(navText, 0.75f),
            ui.button("Scan for nav/gesture settings") {
                val found = SystemTweaks.scanNames(this)
                toast(if (found.isEmpty()) "Nothing readable. On a PC run:\n${SystemTweaks.adbProbeCommand()}" else found.take(12).joinToString("\n"))
            },
            ui.slider("System font size", 0.85f, 2.0f, 0.05f, store.fontScale, { "%.2f×".format(it) }) {
                store.fontScale = it; toast(SystemTweaks.setFontScale(this, it).message)
            },
            ui.slider("Screen density (now $curDpi dpi)", 200f, 640f, 10f,
                if (store.densityDpi > 0) store.densityDpi.toFloat() else curDpi.toFloat(), { "${it.toInt()} dpi" }) {
                store.densityDpi = it.toInt()
                toast(SystemTweaks.setDensity(this, it.toInt()).message + "\nadb alternative: " + SystemTweaks.adbDensityCommand(it.toInt()))
            },
            ui.button("Copy density adb command") { copy("adb", SystemTweaks.adbDensityCommand(store.densityDpi)) },
            ui.button("Reset density to default") { store.densityDpi = 0; toast(SystemTweaks.setDensity(this, 0).message); render() },
            ui.toggle("Re-apply these at boot", store.applyOnBoot) { store.applyOnBoot = it },
            ui.slider("This app's text size", 1.0f, 2.0f, 0.1f, store.uiScale, { "%.1f×".format(it) }) { store.uiScale = it; render() },
            ui.button("Apply all now") {
                toast(SystemTweaks.applyAll(this, store).joinToString("\n") { it.message })
            },
        ))

        // ---- Controls -----------------------------------------------------------------
        root.addView(ui.card(
            ui.title("Controller"),
            ui.text("Remap or disable buttons, globally or per game.", 0.9f),
            ui.button("Edit button mapping") { startActivity(Intent(this, RemapActivity::class.java)) },
        ))

        // ---- Bottom screen --------------------------------------------------------------
        val s = ui.text(statusLine()); statusView = s
        val widgets = WidgetLayout.load(store)
        val defaults = WidgetLayout.defaults()
        val bottom = ui.card(ui.title("Bottom screen"), s)
        bottom.addView(ui.text("Display: " + (BottomScreen.findDisplay(this)?.let { "${it.name} (id ${it.displayId})" } ?: "none found"), 0.8f))
        bottom.addView(ui.button("1. Start listener (for the game mod)") { TelemetryService.start(this) })
        bottom.addView(ui.button("2. Show map + HUD on bottom screen") {
            BottomScreen.launch(this)?.let { toast(it) }
        })
        bottom.addView(ui.button("Test with simulator (no game needed)") {
            TelemetryService.start(this, TelemetryService.ACTION_SIM_ON)
        })
        bottom.addView(ui.button("Stop simulator") { TelemetryService.start(this, TelemetryService.ACTION_SIM_OFF) })
        bottom.addView(ui.text("Long-press a HUD tile on the bottom screen, then drag to move it.", 0.8f))
        bottom.addView(ui.toggle("Hide the entire top-screen HUD", store.hideAllHud) {
            store.hideAllHud = it
            TelemetryService.start(this, TelemetryService.ACTION_PUSH_CONFIG)
        })
        bottom.addView(ui.text("Shows again automatically while the game is paused, so menus stay usable.", 0.8f))
        bottom.addView(ui.toggle("Map turns with the player", store.mapRotate) { store.mapRotate = it })
        bottom.addView(ui.slider("Map zoom", 0.5f, 4f, 0.25f, store.mapZoom, { "%.2f×".format(it) }) { store.mapZoom = it })
        for (w in widgets) {
            val d = defaults.first { it.id == w.id }
            bottom.addView(ui.text(w.label, 1.0f).apply { setTypeface(typeface, android.graphics.Typeface.BOLD) })
            bottom.addView(ui.toggle("Show on bottom screen", w.enabled) { w.enabled = it; saveWidgets(widgets) })
            if (w.hudKey != null)
                bottom.addView(ui.toggle("Hide original on top screen (move)", w.hideOnTop) { w.hideOnTop = it; saveWidgets(widgets) })
            if (w.id != "map") bottom.addView(ui.slider("Size", 0.5f, 2.0f, 0.1f, (w.w / d.w), { "${(it * 100).toInt()}%" }) {
                w.w = (d.w * it).coerceAtMost(1f); w.h = (d.h * it).coerceAtMost(1f)
                w.x = w.x.coerceAtMost(1f - w.w); w.y = w.y.coerceAtMost(1f - w.h); saveWidgets(widgets)
            })
        }
        bottom.addView(ui.button("Reset layout") { store.widgetsJson = ""; TelemetryService.start(this, TelemetryService.ACTION_PUSH_CONFIG); render() })
        root.addView(bottom)

        // ---- Capture fallback ---------------------------------------------------------------
        val regions = RegionStore.load(store)
        val cap = ui.card(
            ui.title("Screen capture (fallback)"),
            ui.text("Copies parts of the top screen to the bottom screen. Can duplicate, not move. Use only if the mod is unavailable.", 0.85f),
            ui.button(if (CaptureHub.active) "Capture is ON" else "Start capture") {
                val mpm = getSystemService(MediaProjectionManager::class.java)
                startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CAPTURE)
            },
            ui.button("Stop capture") { CaptureService.stop(this); render() },
            ui.button("Add a region from the last frame") { startActivity(Intent(this, RegionEditorActivity::class.java)) },
        )
        for (r in regions) cap.addView(ui.toggle(r.name, r.enabled) { r.enabled = it; RegionStore.save(store, regions) })
        if (regions.isNotEmpty()) cap.addView(ui.button("Delete all regions") { store.regionsJson = "[]"; render() })
        root.addView(cap)

        // ---- Log ----------------------------------------------------------------------------
        val lv = ui.text(TelemetryHub.recentLog().takeLast(8).joinToString("\n"), 0.75f); logView = lv
        root.addView(ui.card(ui.title("Link log"), lv))

        statusView = s
        scroll.removeAllViews(); scroll.addView(root)
    }

    private fun saveWidgets(list: List<HudWidget>) {
        WidgetLayout.save(store, list)
        TelemetryService.start(this, TelemetryService.ACTION_PUSH_CONFIG)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_CAPTURE && resultCode == RESULT_OK && data != null) {
            CaptureService.start(this, resultCode, data)
            scroll.postDelayed({ render() }, 600)
        }
    }

    companion object { private const val REQ_CAPTURE = 42 }
}
