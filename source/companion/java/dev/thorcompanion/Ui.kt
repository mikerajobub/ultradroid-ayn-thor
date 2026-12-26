package dev.thorcompanion

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView

/**
 * Tiny view factory for the large-text, large-button UI. Everything is sized from [scale]
 * (the "UI size" slider), independent of the system font scale, so it stays readable
 * even when the system font scale is left alone.
 */
class Ui(private val c: Context, var scale: Float) {

    fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v * scale.coerceAtMost(2f), c.resources.displayMetrics).toInt()
    private fun sp(v: Float) = v * scale

    fun title(s: String) = TextView(c).apply {
        text = s; setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(26f)); setTextColor(Color.WHITE)
        typeface = android.graphics.Typeface.DEFAULT_BOLD; setPadding(0, dp(8f), 0, dp(4f))
    }

    fun text(s: String, mult: Float = 1f) = TextView(c).apply {
        text = s; setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(18f) * mult); setTextColor(Color.rgb(220, 228, 235))
        setPadding(0, dp(4f), 0, dp(4f))
    }

    fun button(label: String, onClick: () -> Unit) = Button(c).apply {
        text = label; isAllCaps = false
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(20f)); minHeight = dp(64f); minimumHeight = dp(64f)
        setTextColor(Color.WHITE)
        background = GradientDrawable().apply { setColor(Color.rgb(48, 96, 130)); cornerRadius = dp(12f).toFloat() }
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(-1, -2).also { it.setMargins(0, dp(6f), 0, dp(6f)) }
    }

    fun toggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit) = Switch(c).apply {
        text = label; isChecked = checked
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(20f)); setTextColor(Color.WHITE)
        minHeight = dp(64f)
        setPadding(0, dp(8f), 0, dp(8f))
        setOnCheckedChangeListener { _, v -> onChange(v) }
    }

    /** Slider with a live value label. Values are mapped from [min]..[max] in [step] increments. */
    fun slider(label: String, min: Float, max: Float, step: Float, value: Float, fmt: (Float) -> String,
               onCommit: (Float) -> Unit): View {
        val col = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(6f), 0, dp(6f)) }
        val lab = text("$label: ${fmt(value)}")
        val steps = ((max - min) / step).toInt()
        val sb = SeekBar(c).apply {
            this.max = steps; progress = ((value - min) / step).toInt().coerceIn(0, steps)
            minimumHeight = dp(48f)
            setPadding(dp(16f), dp(8f), dp(16f), dp(8f))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) { lab.text = "$label: ${fmt(min + p * step)}" }
                override fun onStartTrackingTouch(s: SeekBar) {}
                override fun onStopTrackingTouch(s: SeekBar) { onCommit(min + s.progress * step) }
            })
        }
        col.addView(lab); col.addView(sb)
        return col
    }

    fun card(vararg children: View): LinearLayout = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16f), dp(12f), dp(16f), dp(12f))
        background = GradientDrawable().apply { setColor(Color.rgb(22, 30, 38)); cornerRadius = dp(16f).toFloat() }
        layoutParams = LinearLayout.LayoutParams(-1, -2).also { it.setMargins(0, dp(8f), 0, dp(8f)) }
        children.forEach { addView(it) }
    }

    fun row(vararg children: View, weights: Boolean = true): LinearLayout = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        children.forEach { addView(it, if (weights) LinearLayout.LayoutParams(0, -2, 1f) else LinearLayout.LayoutParams(-2, -2)) }
    }
}

/** Gamepad key codes shown in the remap UI. */
object KeyNames {
    val GAMEPAD: List<Pair<Int, String>> = listOf(
        96 to "A", 97 to "B", 99 to "X", 100 to "Y",
        102 to "L1 (left bumper)", 103 to "R1 (right bumper)", 104 to "L2 (left trigger)", 105 to "R2 (right trigger)",
        106 to "Left stick click", 107 to "Right stick click",
        108 to "Start", 109 to "Select", 110 to "Mode / Home",
        19 to "D-pad up", 20 to "D-pad down", 21 to "D-pad left", 22 to "D-pad right",
    )

    fun name(code: Int): String =
        GAMEPAD.firstOrNull { it.first == code }?.second
            ?: android.view.KeyEvent.keyCodeToString(code).removePrefix("KEYCODE_")
}
