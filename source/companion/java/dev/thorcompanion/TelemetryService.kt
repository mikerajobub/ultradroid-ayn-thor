package dev.thorcompanion

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/**
 * Foreground service that owns the loopback server the in-game mod connects to.
 * Also runs the built-in simulator so the bottom screen can be tested without the game.
 */
class TelemetryService : Service() {

    @Volatile private var running = false
    private var server: ServerSocket? = null
    @Volatile private var out: OutputStreamWriter? = null
    private var sim: TelemetrySimulator? = null
    @Volatile private var bottomShown = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundCompat()
        GameLink.register(application)
        instance = this
        when (intent?.action) {
            ACTION_PUSH_CONFIG -> pushConfig()
            ACTION_SIM_ON -> startSim()
            ACTION_SIM_OFF -> stopSim()
            ACTION_STOP -> { stopSelf(); return START_NOT_STICKY }
            else -> startServer()
        }
        return START_STICKY
    }

    private fun startForegroundCompat() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Companion link", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle("Thor Companion")
            .setContentText("Listening on 127.0.0.1:$TELEMETRY_PORT")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
    }

    private fun startServer() {
        if (running) return
        running = true
        thread(name = "telemetry-accept", isDaemon = true) {
            try {
                server = ServerSocket(TELEMETRY_PORT, 2, InetAddress.getByName("127.0.0.1")).also { ss ->
                    TelemetryHub.setStatus(false, "Listening on 127.0.0.1:$TELEMETRY_PORT")
                    while (running) {
                        val c = ss.accept()
                        serve(c)
                    }
                }
            } catch (e: Exception) {
                if (running) TelemetryHub.setStatus(false, "Socket error: ${e.message}")
            }
        }
    }

    /** One client at a time; a new connection replaces the old one. */
    private fun serve(c: Socket) {
        out?.runCatching { close() }
        c.tcpNoDelay = true
        val w = OutputStreamWriter(c.getOutputStream(), Charsets.UTF_8)
        out = w
        thread(name = "telemetry-read", isDaemon = true) {
            try {
                BufferedReader(InputStreamReader(c.getInputStream(), Charsets.UTF_8), 1 shl 16).use { r ->
                    pushConfig()
                    // The game just connected: put the map + HUD on the bottom screen by itself.
                    GameLink.follow = true
                    if (!bottomShown) {
                        bottomShown = true
                        android.os.Handler(android.os.Looper.getMainLooper()).post { BottomScreen.launch(this@TelemetryService) }
                    }
                    while (true) {
                        val line = r.readLine() ?: break
                        TelemetryHub.handleLine(line)
                    }
                }
            } catch (_: Exception) {
            } finally {
                if (out === w) { out = null; TelemetryHub.setStatus(false, "Mod disconnected") }
                runCatching { c.close() }
            }
        }
    }

    /** Send hide/remap settings to the connected mod (no-op if none). */
    fun pushConfig() {
        val msg = TelemetryHub.configMessage(Store(this), WidgetLayout.load(Store(this)))
        thread(isDaemon = true) {
            runCatching { synchronized(this) { out?.apply { write(msg + "\n"); flush() } } }
        }
    }

    private fun startSim() { if (sim == null) { sim = TelemetrySimulator().also { it.start() } } }
    private fun stopSim() { sim?.stop(); sim = null; TelemetryHub.setStatus(false, "Simulator stopped") }

    override fun onDestroy() {
        running = false
        sim?.stop()
        runCatching { server?.close() }
        runCatching { out?.close() }
        if (instance === this) instance = null
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "link"
        const val ACTION_PUSH_CONFIG = "dev.thorcompanion.PUSH_CONFIG"
        const val ACTION_SIM_ON ="dev.thorcompanion.SIM_ON"
        const val ACTION_SIM_OFF = "dev.thorcompanion.SIM_OFF"
        const val ACTION_STOP = "dev.thorcompanion.STOP"
        @Volatile var instance: TelemetryService? = null

        fun start(c: Context, action: String? = null) {
            c.startForegroundService(Intent(c, TelemetryService::class.java).setAction(action))
        }
        fun stop(c: Context) = c.stopService(Intent(c, TelemetryService::class.java))
    }
}

/** Fake game: a simple two-room level, a player running laps, and some orbiting enemies. */
class TelemetrySimulator {
    @Volatile private var run = false

    fun start() {
        run = true
        TelemetryHub.post(buildMap())
        TelemetryHub.setStatus(true, "Simulator running (no game connected)")
        thread(name = "telemetry-sim", isDaemon = true) {
            var t = 0.0
            val weapons = listOf("Revolver", "Shotgun", "Nailgun", "Railcannon", "Rocket Launcher")
            while (run) {
                val a = t * 0.5
                val px = (40 * Math.cos(a)).toFloat()
                val pz = (22 * Math.sin(a)).toFloat()
                // Heading = direction of travel, Unity yaw (0 = +Z, clockwise).
                val dx = -40 * Math.sin(a); val dz = 22 * Math.cos(a)
                val yaw = Math.toDegrees(Math.atan2(dx, dz)).toFloat()
                val en = FloatArray(8)
                for (i in 0 until 4) {
                    en[i * 2] = (30 * Math.cos(-t * 0.3 + i * 1.57)).toFloat()
                    en[i * 2 + 1] = (14 * Math.sin(-t * 0.3 + i * 1.57)).toFloat()
                }
                val slot = ((t / 6).toInt() % weapons.size)
                TelemetryHub.post(Snapshot(
                    level = "SIM-1", x = px, y = 0f, z = pz, yaw = yaw,
                    speed = (14 + 8 * Math.sin(t)).toFloat(),
                    hp = (60 + 40 * Math.sin(t * 0.2)).toFloat(), hpMax = 100f,
                    stamina = (150 + 150 * Math.sin(t * 0.8)).toFloat(), staminaMax = 300f,
                    slot = slot + 1, variation = slot % 3, weapon = weapons[slot], enemies = en,
                ))
                t += 0.033
                Thread.sleep(33) // 30 Hz, like the mod
            }
        }
    }

    fun stop() { run = false }

    /** A few overlapping boxes, like the collider footprints the mod sends. */
    private fun buildMap(): MapData = MapData("SIM-1", rects = floatArrayOf(
        -50f, -30f, 0f, 30f,   0f, -6f, 20f, 6f,   20f, -30f, 60f, 30f,
        -40f, -20f, -30f, -10f,   30f, 10f, 45f, 25f,   -10f, 20f, 5f, 28f,
    ))
}
