package io.github.wookieboycot.characterchat

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

const val FILL = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

class Look(c: Context) {
    val dark = c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    private fun pick(light: String, night: String) = Color.parseColor(if (dark) night else light)
    val page = pick("#FFFFFF", "#0F1517")
    val text = pick("#172023", "#E8EEF0")
    val soft = pick("#5E6C71", "#93A2A8")
    val theirs = pick("#E9EEF0", "#222D31")
    val mine = pick("#146B5E", "#1D7D6E")
    val accent = pick("#146B5E", "#5CC9B5")
    val line = pick("#DDE4E6", "#263237")
    val warn = pick("#FFF0D9", "#3B2E17")
    val warnText = pick("#6B4300", "#F3D19A")
    val bad = pick("#B3261E", "#FF9A92")
}

fun Context.dp(v: Number) = (v.toFloat() * resources.displayMetrics.density + 0.5f).toInt()
fun Context.round(color: Int, radius: Number = 22) = GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }
fun Context.press(under: GradientDrawable, look: Look) = RippleDrawable(ColorStateList.valueOf(look.soft and 0x33FFFFFF), under, round(Color.WHITE, 22).apply { cornerRadius = under.cornerRadius })

fun Context.label(text: CharSequence, size: Number, color: Int, bold: Boolean = false) = TextView(this).apply {
    this.text = text; textSize = size.toFloat(); setTextColor(color)
    if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
}
fun Context.button(text: String, look: Look, filled: Boolean = false, onTap: () -> Unit) = label(text, 15, if (filled) Color.WHITE else look.accent, true).apply {
    gravity = Gravity.CENTER; minHeight = dp(48); setPadding(dp(18), dp(6), dp(18), dp(6))
    background = press(if (filled) round(look.mine, 24) else round(look.theirs, 24), look)
    setOnClickListener { onTap() }
    accessibilityDelegate = object : View.AccessibilityDelegate() {
        override fun onInitializeAccessibilityNodeInfo(v: View, i: android.view.accessibility.AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(v, i); i.className = "android.widget.Button"
        }
    }
}
fun column(c: Context) = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
fun row(c: Context) = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }
fun lp(w: Int, h: Int, weight: Float = 0f, left: Int = 0, top: Int = 0, right: Int = 0, bottom: Int = 0) =
    LinearLayout.LayoutParams(w, h, weight).apply { setMargins(left, top, right, bottom) }

/** The colored circle with a character's first letter. */
fun Context.face(name: String, size: Int, look: Look) = label(name.trim().take(1).uppercase(), size * 0.42f, Color.WHITE, true).apply {
    gravity = Gravity.CENTER; background = round(look.mine, size); includeFontPadding = false
    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
}

/** Shows [root], clear of the camera, the system bars and the keyboard. */
fun Activity.show(root: View, look: Look) {
    root.setBackgroundColor(look.page)
    root.setOnApplyWindowInsetsListener { v, i ->
        val s = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
        v.setPadding(s.left, s.top, s.right, s.bottom)
        WindowInsets.CONSUMED
    }
    setContentView(root)
    val light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
    window.insetsController?.setSystemBarsAppearance(if (look.dark) 0 else light, light)
}

/** A page with a back arrow and a title. Returns the column to put things in. */
fun Activity.page(title: String, look: Look): LinearLayout {
    val body = column(this).apply { setPadding(dp(20), dp(4), dp(20), dp(32)) }
    val top = row(this).apply {
        setPadding(dp(6), dp(4), dp(20), dp(4))
        addView(label("‹", 34, look.text).apply {
            gravity = Gravity.CENTER; contentDescription = "Back"; includeFontPadding = false
            background = press(round(look.page, 24), look); setOnClickListener { finish() }
        }, lp(dp(48), dp(48)))
        addView(label(title, 21, look.text, true), lp(0, WRAP, 1f, left = dp(6)))
    }
    show(column(this).apply {
        addView(top)
        addView(ScrollView(context).apply { addView(body) }, lp(FILL, 0, 1f))
    }, look)
    return body
}

/** Three dots that take turns, while a reply is being written. */
class TypingView(c: Context, private val color: Int) : View(c) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val still = android.animation.ValueAnimator.areAnimatorsEnabled().not()
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(context.dp(64), context.dp(40))
    override fun onDraw(canvas: Canvas) {
        val t = (System.currentTimeMillis() % 1200) / 1200f
        for (i in 0..2) {
            val wave = if (still) 0.5f else (0.5f + 0.5f * kotlin.math.sin((t - i * 0.16f) * 2 * Math.PI)).toFloat()
            paint.color = color; paint.alpha = (90 + 150 * wave).toInt()
            canvas.drawCircle(width / 2f + (i - 1) * context.dp(12), height / 2f - context.dp(3) * wave, context.dp(4).toFloat(), paint)
        }
        if (!still && isShown) postInvalidateDelayed(32)
    }
}
