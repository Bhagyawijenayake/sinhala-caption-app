package app.sinhalacaptions

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/** The app's colours, text sizes and controls. */
class Look(private val context: Context) {
    val ink = Color.rgb(24, 38, 34)
    val muted = Color.rgb(84, 99, 93)
    val teal = Color.rgb(15, 118, 110)
    val amber = Color.rgb(154, 82, 0)
    private val border = Color.rgb(148, 163, 158)

    fun dp(v: Int) = (v * context.resources.displayMetrics.density).toInt()
    fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    fun row() = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
    fun wide(top: Int = 12, height: Int = 52) = LinearLayout.LayoutParams(MATCH_PARENT, dp(height)).apply { topMargin = dp(top) }

    fun title(value: String) = TextView(context).apply {
        text = value; textSize = 22f; setTextColor(ink); typeface = Typeface.DEFAULT_BOLD
    }

    fun text(value: String, color: Int = muted, size: Float = 16f) = TextView(context).apply {
        text = value; textSize = size; setTextColor(color); setPadding(0, dp(8), 0, 0); setLineSpacing(0f, 1.15f)
    }

    fun input(hintText: String, lines: Int = 1) = EditText(context).apply {
        hint = hintText
        textSize = 17f
        setTextColor(ink)
        setHintTextColor(Color.rgb(100, 112, 107))
        background = shape(Color.WHITE).apply { setStroke(dp(1), border) }
        setPadding(dp(12), dp(12), dp(12), dp(12))
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        gravity = if (lines > 1) Gravity.TOP else Gravity.CENTER_VERTICAL
        minLines = lines
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) }
    }

    fun button(value: String, main: Boolean, action: () -> Unit) = Button(context).apply {
        text = value
        isAllCaps = false
        textSize = 16f
        stateListAnimator = null
        background = shape(Color.WHITE).apply {
            color = states(if (main) Color.rgb(222, 228, 225) else Color.rgb(240, 243, 241), if (main) teal else Color.rgb(222, 240, 236))
        }
        setTextColor(states(Color.rgb(100, 112, 107), if (main) Color.WHITE else teal))
        setOnClickListener { action() }
    }

    fun link(value: String, action: () -> Unit) = TextView(context).apply {
        text = value
        textSize = 16f
        setTextColor(teal)
        gravity = Gravity.CENTER_VERTICAL
        minHeight = dp(48)
        isClickable = true
        isFocusable = true
        setOnClickListener { action() }
    }

    private fun shape(fill: Int) = GradientDrawable().apply { setColor(fill); cornerRadius = dp(12).toFloat() }
    private fun states(off: Int, on: Int) =
        ColorStateList(arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()), intArrayOf(off, on))
}
