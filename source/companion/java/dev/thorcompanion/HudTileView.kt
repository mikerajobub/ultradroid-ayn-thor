package dev.thorcompanion

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View

/** A single HUD tile: "speed", "weapon", "health" or "stamina", in the same black/red look as the map. */
class HudTileView(context: Context, private val kind: String, private val title: String) : View(context) {

    @Suppress("unused") private val fontInit = Look.load(context)
    private val GREEN = 0xFF3FD04A.toInt()
    private val BLUE = 0xFF3A86FF.toInt()
    private var value = "-"
    private var sub = ""
    private var fill = -1f // 0..1 for bars, -1 for none
    private var barColor = Look.RED

    private fun p(color: Int, style: Paint.Style = Paint.Style.FILL, w: Float = 1f) =
        Paint().apply { isAntiAlias = false; this.color = color; this.style = style; strokeWidth = w; typeface = Look.FONT }

    private val bg = p(0xFF2A100A.toInt())
    private val litEdge = p(Look.EDGE)
    private val shadeEdge = p(Look.EDGE_DARK)
    private val inset = p(0xFF0B0504.toInt())
    private val label = p(Look.EDGE)
    private val big = p(Look.WHITE)
    private val smallWhite = p(Look.BONE_DIM)
    private val barBack = p(Look.DEEP)
    private val bar = p(Look.RED)

    fun update(s: Snapshot) {
        when (kind) {
            "speed" -> { value = "%.1f".format(s.speed); sub = "UNITS/S"; fill = -1f }
            "weapon" -> {
                val armed = s.slot > 0
                value = if (armed) s.weapon.ifBlank { "SLOT ${s.slot}" }.uppercase() else "UNARMED"
                sub = if (armed) "SLOT ${s.slot}  VAR ${s.variation + 1}" else ""
                fill = -1f
            }
            // Raw in-game numbers, no conversion: hp as the game stores it, stamina as its boost charge.
            "health" -> { value = "${s.hp.toInt()}"; sub = ""; fill = (s.hp / s.hpMax).coerceIn(0f, 1f); barColor = GREEN }
            "stamina" -> { value = "${s.stamina.toInt()}"; sub = ""; fill = (s.stamina / s.staminaMax).coerceIn(0f, 1f); barColor = BLUE }
        }
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val m = h * 0.10f
        // Quake-style beveled slab: lit top/left, shaded bottom/right, dark inset.
        val t = 5f
        c.drawRect(0f, 0f, w, h, bg)
        c.drawRect(0f, 0f, w, t, litEdge); c.drawRect(0f, 0f, t, h, litEdge)
        c.drawRect(0f, h - t, w, h, shadeEdge); c.drawRect(w - t, 0f, w, h, shadeEdge)
        c.drawRect(t + 3f, t + 3f, w - t - 3f, h - t - 3f, inset)

        label.textSize = h * 0.18f
        c.drawText(title.uppercase(), m * 1.6f, h * 0.28f, label)

        if (fill >= 0f) {
            val bh = h * 0.22f
            val top = h - bh - m * 1.1f
            c.drawRect(m * 1.6f, top, w - m * 1.6f, top + bh, barBack)
            bar.color = barColor
            // Segmented fill: ten blocks, like a blocky game gauge.
            val full = w - m * 3.2f
            val seg = full / 10f
            val lit = Math.ceil((fill * 10f).toDouble()).toInt()
            for (i in 0 until lit) c.drawRect(m * 1.6f + i * seg + 2f, top + 2f, m * 1.6f + (i + 1) * seg - 2f, top + bh - 2f, bar)
        }

        val maxW = w - m * 3.2f
        big.textSize = h * if (kind == "weapon") 0.28f else if (fill >= 0f) 0.34f else 0.42f
        while (big.measureText(value) > maxW && big.textSize > 10f) big.textSize -= 2f
        c.drawText(value, m * 1.6f, if (fill >= 0f) h * 0.58f else h * 0.68f, big)
        if (sub.isNotEmpty()) {
            smallWhite.textSize = h * 0.15f
            while (smallWhite.measureText(sub) > maxW && smallWhite.textSize > 8f) smallWhite.textSize -= 1f
            c.drawText(sub, m * 1.6f, h * 0.90f, smallWhite)
        }
    }
}
