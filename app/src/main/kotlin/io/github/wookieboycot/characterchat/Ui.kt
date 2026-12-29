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

class Look(c: Context, tint: Int = 0) {
    val dark = isDark(c)
    private fun pick(light: String, night: String) = Color.parseColor(if (dark) night else light)
    val page = pick("#FFFFFF", if (c.app.prefs.black) "#000000" else "#0F1517")
    val text = pick("#172023", "#E8EEF0")
    val soft = pick("#5E6C71", "#93A2A8")
    val theirs = pick("#E9EEF0", "#222D31")
    val mine = if (tint != 0) tint else pick("#146B5E", "#1D7D6E")
    val accent = if (tint != 0 && !dark) tint else pick("#146B5E", "#5CC9B5")
    val line = pick("#DDE4E6", "#263237")
    val warn = pick("#FFF0D9", "#3B2E17")
    val warnText = pick("#6B4300", "#F3D19A")
    val bad = pick("#B3261E", "#FF9A92")

    companion object {
        /** The person's own choice counts right away. Android can need a moment to pass it on. */
        fun isDark(c: Context) = when (c.app.prefs.dark) { 1 -> true; 2 -> false; else -> c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES }
    }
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
fun Context.letter(name: String, size: Int, look: Look) = label(name.trim().take(1).uppercase(), size * 0.42f, Color.WHITE, true).apply {
    gravity = Gravity.CENTER; background = round(look.mine, size); includeFontPadding = false
    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
}

/** A character's picture, or its first letter. */
fun Context.face(p: Person, size: Int): View {
    val letter = letter(p.name, size, Look(this, p.color))
    if (p.face.isEmpty()) return letter
    return android.widget.ImageView(this).apply {
        scaleType = android.widget.ImageView.ScaleType.CENTER_CROP; background = round(p.color, size); clipToOutline = true
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        app.pictures.load(p.face) { b -> if (b != null) setImageBitmap(b) }
    }
}

/** The picture with a soft ring of color around it that shows the mood. */
fun Context.glowing(p: Person, size: Int, mood: Mood?): View {
    val f = face(p, size); val edge = dp(7)
    return android.widget.FrameLayout(this).apply {
        setPadding(edge, edge, edge, edge); addView(f, android.widget.FrameLayout.LayoutParams(dp(size), dp(size)))
        if (mood != null) background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(mood.color, mood.color, mood.color and 0xFFFFFF)).apply {
            shape = GradientDrawable.OVAL; gradientType = GradientDrawable.RADIAL_GRADIENT; gradientRadius = dp(size / 2 + 7).toFloat()
            setColors(intArrayOf(mood.color, mood.color, mood.color and 0xFFFFFF), floatArrayOf(0f, 0.82f, 1f))
        }
    }
}

/** A picture that fills the space, zoomed and moved, with a layer over it that keeps the texts readable. */
class BackgroundView(c: Context, private val look: Look) : View(c) {
    private var picture: android.graphics.drawable.Drawable? = null
    var at = Background(); private set
    val shows get() = picture != null

    /** Moving pictures stand still in power saver, when animations are off, and when nobody sees them. */
    private fun play() {
        val a = picture as? android.graphics.drawable.AnimatedImageDrawable ?: return
        if (isShown && hasWindowFocus() && android.animation.ValueAnimator.areAnimatorsEnabled() && !context.app.brain.saving()) a.start() else a.stop()
    }
    override fun verifyDrawable(d: android.graphics.drawable.Drawable) = d === picture || super.verifyDrawable(d)
    override fun onVisibilityAggregated(on: Boolean) { super.onVisibilityAggregated(on); play() }
    override fun onWindowFocusChanged(on: Boolean) { super.onWindowFocusChanged(on); play() }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); (picture as? android.graphics.drawable.AnimatedImageDrawable)?.stop() }

    fun show(b: Background, onReady: () -> Unit = {}) {
        val old = at; at = b
        if (b.file != old.file || (picture == null && b.file.isNotEmpty())) { picture?.callback = null; picture = null; context.app.pictures.drawable(b.file) { if (at.file == b.file) { picture = it; it?.callback = this; blur(); play(); invalidate(); onReady() } } }
        else if (b.blur != old.blur) blur()
        invalidate()
    }
    private fun blur() {
        val r = context.dp(at.blur).toFloat()
        setRenderEffect(if (r > 0 && picture != null) android.graphics.RenderEffect.createBlurEffect(r, r, android.graphics.Shader.TileMode.CLAMP) else null)
    }
    private fun size(b: android.graphics.drawable.Drawable) = maxOf(width.toFloat() / b.intrinsicWidth, height.toFloat() / b.intrinsicHeight) * at.zoom

    /** Moves by [dx] and [dy] pixels and zooms by [by], without letting an edge show. */
    fun move(dx: Float, dy: Float, by: Float): Background {
        val b = picture ?: return at
        at = at.copy(zoom = (at.zoom * by).coerceIn(1f, 5f))
        val s = size(b); val hw = width / (2 * s * b.intrinsicWidth); val hh = height / (2 * s * b.intrinsicHeight)
        at = at.copy(x = (at.x - dx / (s * b.intrinsicWidth)).coerceIn(hw.coerceAtMost(0.5f), (1 - hw).coerceAtLeast(0.5f)), y = (at.y - dy / (s * b.intrinsicHeight)).coerceIn(hh.coerceAtMost(0.5f), (1 - hh).coerceAtLeast(0.5f)))
        invalidate()
        return at
    }

    override fun onDraw(c: Canvas) {
        val b = picture ?: return
        if (width == 0) return
        val s = size(b); val w = b.intrinsicWidth * s; val h = b.intrinsicHeight * s
        val left = (width / 2f - at.x * w).coerceIn(width - w, 0f); val top = (height / 2f - at.y * h).coerceIn(height - h, 0f)
        b.setBounds(left.toInt(), top.toInt(), kotlin.math.ceil(left + w).toInt(), kotlin.math.ceil(top + h).toInt())
        b.draw(c)
        c.drawColor(look.page and 0xFFFFFF or (at.dim * 255 / 100 shl 24))
    }
}

/** The shape of a text. A side that faces its sender is tighter inside a group. */
fun Context.bubble(p: Person, mine: Boolean, first: Boolean, last: Boolean, look: Look) = GradientDrawable().apply {
    val big = dp(when (p.bubble) { Bubble.ROUND -> 20; Bubble.SOFT -> 12; Bubble.SHARP -> 3 }).toFloat()
    val small = minOf(big, dp(if (p.bubble == Bubble.ROUND) 6 else 4).toFloat())
    val top = if (first) big else small; val bottom = if (last) big else small
    setColor(if (mine) p.color else look.theirs)
    cornerRadii = if (mine) floatArrayOf(big, big, top, top, bottom, bottom, big, big) else floatArrayOf(top, top, big, big, big, big, bottom, bottom)
}

/** Rows for a settings page. [refresh] makes them all show what is stored now. */
class Form(val c: Activity, val look: Look, val body: LinearLayout) {
    private val updates = ArrayList<() -> Unit>()
    fun refresh() = updates.forEach { it() }
    fun onRefresh(f: () -> Unit) { updates += f }

    fun title(text: String, under: String = "") {
        body.addView(c.label(text, 19, look.text, true), lp(FILL, WRAP, top = c.dp(26), bottom = if (under.isEmpty()) c.dp(10) else 0))
        if (under.isNotEmpty()) body.addView(c.label(under, 14, look.soft), lp(FILL, WRAP, top = c.dp(3), bottom = c.dp(10)))
    }
    fun note(text: () -> String) { val v = c.label("", 14, look.soft); body.addView(v, lp(FILL, WRAP, bottom = c.dp(10))); updates += { v.text = text(); v.visibility = if (v.text.isEmpty()) View.GONE else View.VISIBLE } }

    /** A row that opens something. The second line shows the value it has now. */
    fun link(text: String, value: (() -> String)? = null, onTap: () -> Unit): View {
        val v = c.label("", 13, look.soft)
        val row = column(c).apply {
            background = c.press(c.round(look.theirs, 16), look); setPadding(c.dp(16), c.dp(13), c.dp(16), c.dp(13)); minimumHeight = c.dp(50); gravity = Gravity.CENTER_VERTICAL
            addView(c.label(text, 16, look.text)); if (value != null) addView(v)
            setOnClickListener { onTap(); refresh() }
        }
        body.addView(row, lp(FILL, WRAP, bottom = c.dp(8)))
        if (value != null) updates += { v.text = value() }
        return row
    }

    fun switch(text: String, under: String, get: () -> Boolean, set: (Boolean) -> Unit) {
        val s = android.widget.Switch(c).apply { isClickable = false; isFocusable = false; contentDescription = text }
        body.addView(row(c).apply {
            background = c.press(c.round(look.theirs, 16), look); setPadding(c.dp(16), c.dp(12), c.dp(14), c.dp(12))
            addView(column(c).apply { addView(c.label(text, 16, look.text)); if (under.isNotEmpty()) addView(c.label(under, 13, look.soft)) }, lp(0, WRAP, 1f, right = c.dp(12)))
            addView(s)
            setOnClickListener { set(!get()); refresh() }
        }, lp(FILL, WRAP, bottom = c.dp(8)))
        updates += { s.isChecked = get() }
    }

    /** One choice out of a few, as buttons that wrap to the next line. */
    fun choice(names: List<String>, get: () -> Int, set: (Int) -> Unit) {
        val box = Wrap(c)
        val all = names.mapIndexed { i, n -> c.label(n, 15, look.text).apply {
            setPadding(c.dp(16), c.dp(12), c.dp(16), c.dp(12)); minHeight = c.dp(46); gravity = Gravity.CENTER
            setOnClickListener { set(i); refresh() }
            box.addView(this)
        } }
        body.addView(box, lp(FILL, WRAP, bottom = c.dp(8)))
        updates += { val now = get(); all.forEachIndexed { i, v -> v.background = c.press(c.round(if (i == now) look.mine else look.theirs, 23), look); v.setTextColor(if (i == now) Color.WHITE else look.text); v.isSelected = i == now } }
    }

    fun slider(text: String, most: Int, show: (Int) -> String, get: () -> Int, set: (Int) -> Unit) {
        val v = c.label("", 14, look.soft)
        val bar = android.widget.SeekBar(c).apply {
            max = most; contentDescription = text; progressTintList = ColorStateList.valueOf(look.accent); thumbTintList = progressTintList; setPadding(c.dp(12), c.dp(12), c.dp(12), c.dp(12))
            setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(b: android.widget.SeekBar, n: Int, byHand: Boolean) { if (byHand) { set(n); v.text = "$text: ${show(n)}" } }
                override fun onStartTrackingTouch(b: android.widget.SeekBar) {}
                override fun onStopTrackingTouch(b: android.widget.SeekBar) {}
            })
        }
        body.addView(v, lp(FILL, WRAP, top = c.dp(8))); body.addView(bar, lp(FILL, WRAP, bottom = c.dp(4)))
        updates += { bar.progress = get(); v.text = "$text: ${show(get())}" }
    }

    fun field(title: String, value: String, lines: Int = 1, hint: String = ""): android.widget.EditText {
        body.addView(c.label(title, 14, look.soft, true), lp(FILL, WRAP, top = c.dp(16), bottom = c.dp(6)))
        return android.widget.EditText(c).apply {
            id = View.generateViewId(); setText(value); this.hint = hint; setHintTextColor(look.soft); textSize = 16f; setTextColor(look.text)
            background = c.round(look.theirs, 16); setPadding(c.dp(16), c.dp(12), c.dp(16), c.dp(12)); contentDescription = title
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or (if (lines > 1) android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE else 0)
            if (lines > 1) { minLines = lines; gravity = Gravity.TOP }
            body.addView(this, lp(FILL, WRAP))
        }
    }
}

/** Puts views next to each other and starts a new line when one doesn't fit. */
class Wrap(c: Context) : ViewGroup(c) {
    private val space = c.dp(8)
    private fun place(width: Int, put: Boolean): Int {
        var x = 0; var y = 0; var line = 0
        for (i in 0 until childCount) {
            val v = getChildAt(i)
            if (x > 0 && x + v.measuredWidth > width) { x = 0; y += line + space; line = 0 }
            if (put) v.layout(x, y, x + v.measuredWidth, y + v.measuredHeight)
            x += v.measuredWidth + space; line = maxOf(line, v.measuredHeight)
        }
        return y + line
    }
    override fun onMeasure(w: Int, h: Int) {
        val width = MeasureSpec.getSize(w)
        for (i in 0 until childCount) getChildAt(i).measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.AT_MOST), MeasureSpec.UNSPECIFIED)
        setMeasuredDimension(width, place(width, false))
    }
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) { place(r - l, true) }
}

fun Activity.ask(text: String, yes: String, onYes: () -> Unit) {
    android.app.AlertDialog.Builder(this).setMessage(text).setNegativeButton("Cancel", null).setPositiveButton(yes) { _, _ -> onYes() }.show()
}
fun Activity.tell(text: String) { android.app.AlertDialog.Builder(this).setMessage(text).setPositiveButton("OK", null).show() }

/** Asks for one number. */
fun Activity.number(title: String, now: Int, range: IntRange, set: (Int) -> Unit) {
    val box = android.widget.EditText(this).apply { inputType = android.text.InputType.TYPE_CLASS_NUMBER; setText("$now"); selectAll() }
    val holder = LinearLayout(this).apply { setPadding(dp(20), dp(12), dp(20), 0); addView(box, lp(FILL, WRAP)) }
    android.app.AlertDialog.Builder(this).setTitle(title).setView(holder).setNegativeButton("Cancel", null)
        .setPositiveButton("Save") { _, _ -> box.text.toString().toLongOrNull()?.let { set(it.coerceIn(range.first.toLong(), range.last.toLong()).toInt()) } }.show()
}

/** Asks for a length of time, in the unit that fits it. */
fun Activity.span(title: String, now: Int, least: Int, set: (Int) -> Unit) {
    val units = listOf(1 to "minutes", 60 to "hours", 1440 to "days")
    val fits = units.last { now >= it.first && now % it.first == 0 || it.first == 1 }
    val box = android.widget.EditText(this).apply { inputType = android.text.InputType.TYPE_CLASS_NUMBER; setText("${now / fits.first}"); selectAll() }
    val unit = android.widget.Spinner(this).apply { adapter = android.widget.ArrayAdapter(this@span, android.R.layout.simple_spinner_dropdown_item, units.map { it.second }); setSelection(units.indexOf(fits)) }
    val holder = row(this).apply { setPadding(dp(20), dp(12), dp(20), 0); addView(box, lp(0, WRAP, 1f)); addView(unit) }
    android.app.AlertDialog.Builder(this).setTitle(title).setView(holder).setNegativeButton("Cancel", null)
        .setPositiveButton("Save") { _, _ -> box.text.toString().toLongOrNull()?.let { set((it * units[unit.selectedItemPosition].first).coerceIn(least.toLong(), 10080).toInt()) } }.show()
}

fun Activity.clock(now: Int, title: String, set: (Int) -> Unit) {
    android.app.TimePickerDialog(this, { _, h, m -> set(h * 60 + m) }, now / 60, now % 60, android.text.format.DateFormat.is24HourFormat(this)).apply { setTitle(title) }.show()
}

/** Shows [root], clear of the camera, the system bars and the keyboard. */
fun Activity.show(root: View, look: Look) {
    root.setBackgroundColor(look.page)
    root.setOnApplyWindowInsetsListener { v, i ->
        val s = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
        v.setPadding(s.left, s.top, s.right, s.bottom)
        WindowInsets.CONSUMED
    }
    window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(look.page))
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
