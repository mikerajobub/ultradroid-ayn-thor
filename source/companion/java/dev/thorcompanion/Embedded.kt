package dev.thorcompanion

import android.app.Application
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.io.File
import java.io.OutputStreamWriter
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

/**
 * Runs the bottom screen from code the mod loads at run time, for installs where the companion is not part of the
 * game's APK. Nothing here needs a manifest entry: no service, no activity of its own. It does the job of
 * [TelemetryService]: listen for the mod, show the bottom screen, send it the settings.
 */
object Embedded {
    private var started = false

    @JvmStatic
    @Synchronized
    fun start(app: Application, fontFile: String) {
        if (started) return
        started = true
        if (File(fontFile).isFile) {
            try { Look.FONT = Typeface.createFromFile(fontFile) } catch (e: Exception) { Log.w("ThorLink", "font: $e") }
        }
        GameLink.register(app)
        thread(name = "telemetry-accept", isDaemon = true) {
            try {
                val server = ServerSocket(TELEMETRY_PORT, 2, InetAddress.getByName("127.0.0.1"))
                while (true) serve(app, server.accept())
            } catch (e: Exception) {
                Log.w("ThorLink", "socket: $e")
            }
        }
    }

    private fun serve(app: Application, client: java.net.Socket) = thread(name = "telemetry-read", isDaemon = true) {
        try {
            client.use { c ->
                c.tcpNoDelay = true
                val store = Store(app)
                val out = OutputStreamWriter(c.getOutputStream(), Charsets.UTF_8)
                out.write(TelemetryHub.configMessage(store, WidgetLayout.load(store)) + "\n")
                out.flush()
                GameLink.follow = true
                Handler(Looper.getMainLooper()).post { BottomScreen.launch(app)?.let { Log.w("ThorLink", it) } }
                c.getInputStream().bufferedReader().forEachLine { TelemetryHub.handleLine(it) }
            }
        } catch (e: Exception) {
            Log.w("ThorLink", "link: $e")
        }
    }
}
