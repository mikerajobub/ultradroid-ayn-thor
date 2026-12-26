package dev.thorcompanion

import android.accessibilityservice.AccessibilityService
import android.view.InputDevice
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent

/**
 * Android-wide button BLOCKING for any app.
 *
 * Honest limits: an accessibility service can swallow a key event but cannot inject a different one
 * (no root, no shell). So this service only implements "disabled". Real remapping (swap A and B,
 * holds, etc.) is done INSIDE ULTRAKILL by the mod, which rewrites the key events before the game sees
 * them - see mod/ and docs/PROTOCOL.md. Disabled buttons are handled by both layers.
 */
class RemapService : AccessibilityService() {

    private lateinit var store: Store
    @Volatile private var pkg: String? = null
    /** Foreground window class. The companion now shares the game's package, so package alone can't tell them apart. */
    @Volatile private var cls: String? = null
    private var cache: Map<Int, Int> = emptyMap()
    private var cachePkg: String? = "\u0000"
    private var cacheAt = 0L

    override fun onServiceConnected() {
        store = Store(this)
        serviceInfo = serviceInfo.apply { flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS }
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        if (e.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val p = e.packageName?.toString() ?: return
        // System UI (shade, nav) must not count as "the foreground game".
        if (p.startsWith("com.android.systemui") || p == "android") return
        pkg = p
        cls = e.className?.toString()
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val p = pkg
        // Never block the companion's own screens (the remap screen must see every button to learn it).
        if (cls?.startsWith("dev.thorcompanion.") == true) return false
        val src = event.source
        if (src and InputDevice.SOURCE_GAMEPAD == 0 && src and InputDevice.SOURCE_JOYSTICK == 0 && src and InputDevice.SOURCE_DPAD == 0) return false

        val now = System.currentTimeMillis()
        if (p != cachePkg || now - cacheAt > 1500) {
            cache = RemapTable.effective(store, p); cachePkg = p; cacheAt = now
        }
        return cache[event.keyCode] == RemapTable.DISABLED
    }

    override fun onInterrupt() {}
}
