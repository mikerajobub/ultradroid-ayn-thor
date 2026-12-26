package dev.thorcompanion

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Re-applies display tweaks after a reboot (only what the granted permissions allow). */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val store = Store(context)
        if (store.applyOnBoot) SystemTweaks.applyAll(context, store)
    }
}
