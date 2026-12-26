package dev.thorcompanion

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.view.Display

/**
 * Ties the bottom-screen content to the game's own window. The companion lives in the game's process, so it can
 * watch the game activity directly: when the game stops (minimized / home / app switch) the bottom screen closes,
 * and when the game starts again it comes back. Does nothing until the mod has connected once.
 *
 * The bottom screen is a Presentation owned by the game activity (not an activity of its own), so it never takes
 * input focus away from the game and never makes the game think it has been paused.
 */
object GameLink : Application.ActivityLifecycleCallbacks {

    private const val GAME_ACTIVITY = "com.unity3d.player.UnityPlayerActivity"
    private var registered = false
    private var shown: BottomPresentation? = null

    /** The game's window, while it is started. */
    @Volatile var game: Activity? = null

    /** Set when the mod first connects; from then on the bottom screen follows the game. */
    @Volatile var follow = false

    fun register(app: Application) {
        if (registered) return
        registered = true
        app.registerActivityLifecycleCallbacks(this)
    }

    private fun isGame(a: Activity) = a.javaClass.name == GAME_ACTIVITY

    /** The game's window: seen starting, or (when we registered after it started) Unity's own static reference. */
    fun currentGame(): Activity? = game ?: runCatching {
        Class.forName(GAME_ACTIVITY.replace("UnityPlayerActivity", "UnityPlayer")).getField("currentActivity").get(null) as? Activity
    }.getOrNull()

    /** Show (or keep showing) the bottom screen on [d], owned by [host]. Call on the main thread. */
    fun show(host: Activity, d: Display): String? {
        if (shown?.isShowing == true) return null
        return runCatching {
            shown = BottomPresentation(host, d).also { it.show() }
            null
        }.getOrElse { "Could not show the bottom screen on display ${d.displayId}: ${it.message}" }
    }

    fun hide() { runCatching { shown?.dismiss() }; shown = null }

    override fun onActivityStarted(a: Activity) {
        if (!isGame(a)) return
        game = a
        if (follow) BottomScreen.findDisplay(a)?.let { show(a, it) }
    }

    override fun onActivityStopped(a: Activity) {
        if (!isGame(a)) return
        if (game === a) game = null
        hide()
    }

    override fun onActivityDestroyed(a: Activity) { if (isGame(a)) { if (game === a) game = null; hide() } }

    override fun onActivityCreated(a: Activity, s: Bundle?) {}
    override fun onActivityResumed(a: Activity) {}
    override fun onActivityPaused(a: Activity) {}
    override fun onActivitySaveInstanceState(a: Activity, o: Bundle) {}
}
