package dev.thorcompanion

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.os.Bundle
import android.view.InputDevice
import android.view.KeyEvent
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView

/** Global and per-game controller remapping, with a disable option per button. */
class RemapActivity : Activity() {

    private lateinit var store: Store
    private lateinit var ui: Ui
    private lateinit var list: LinearLayout
    private lateinit var profileInfo: android.widget.TextView
    private var profile = Store.GLOBAL
    private var learning = false

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        store = Store(this); ui = Ui(this, store.uiScale)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(16f), ui.dp(12f), ui.dp(16f), ui.dp(12f)) }
        val scroll = ScrollView(this).apply { setBackgroundColor(Color.rgb(10, 14, 18)); addView(root) }
        setContentView(scroll)

        root.addView(ui.title("Controller buttons"))
        root.addView(ui.text("Remaps run inside ULTRAKILL through the mod, so held buttons keep working. " +
            "\"Disabled\" also blocks the button in any app (needs the accessibility service).", 0.85f))

        profileInfo = ui.text("")
        root.addView(ui.card(
            profileInfo,
            ui.row(
                ui.button("Global") { profile = Store.GLOBAL; refresh() },
                ui.button("This game") { profile = store.gamePackage; refresh() },
            ),
            ui.button("Change game package") { askPackage() },
            ui.button("Learn: press a controller button") { learning = true; toast("Press a button on the controller…") },
        ))
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(list)
        root.addView(ui.button("Clear this profile") {
            val t = RemapTable.load(store); t.remove(profile); RemapTable.save(store, t); pushConfig(); refresh()
        })
        root.addView(ui.button("Done") { finish() })
        refresh()
    }

    private fun refresh() {
        profileInfo.text = if (profile == Store.GLOBAL) "Editing: GLOBAL (all games)" else "Editing: ${profile}"
        list.removeAllViews()
        val map = RemapTable.load(store)[profile] ?: emptyMap()
        for ((code, name) in KeyNames.GAMEPAD) {
            val cur = map[code]
            val desc = when (cur) {
                null -> "unchanged"
                RemapTable.DISABLED -> "DISABLED"
                else -> "acts as ${KeyNames.name(cur)}"
            }
            list.addView(ui.button("$name  →  $desc") { chooseTarget(code) })
        }
    }

    private fun chooseTarget(code: Int) {
        val labels = mutableListOf("Unchanged", "Disabled")
        val codes = mutableListOf(-2, RemapTable.DISABLED)
        for ((c, n) in KeyNames.GAMEPAD) if (c != code) { labels += "Acts as $n"; codes += c }
        AlertDialog.Builder(this).setTitle("${KeyNames.name(code)} should be…")
            .setItems(labels.toTypedArray()) { _, i ->
                val t = RemapTable.load(store)
                val m = t.getOrPut(profile) { mutableMapOf() }
                if (codes[i] == -2) m.remove(code) else m[code] = codes[i]
                RemapTable.save(store, t); pushConfig(); refresh()
            }.show()
    }

    private fun askPackage() {
        val et = EditText(this).apply { setText(store.gamePackage); textSize = 20f }
        AlertDialog.Builder(this).setTitle("Game package name").setView(et)
            .setPositiveButton("Save") { _, _ ->
                store.gamePackage = et.text.toString().trim().ifEmpty { Store.GAME_PACKAGE }
                if (profile != Store.GLOBAL) profile = store.gamePackage
                pushConfig(); refresh()
            }.setNegativeButton("Cancel", null).show()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (learning) {
            val s = event.source
            if (s and (InputDevice.SOURCE_GAMEPAD or InputDevice.SOURCE_JOYSTICK or InputDevice.SOURCE_DPAD) != 0) {
                learning = false
                chooseTarget(keyCode)
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun pushConfig() = TelemetryService.start(this, TelemetryService.ACTION_PUSH_CONFIG)
    private fun toast(s: String) = android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show()
}
