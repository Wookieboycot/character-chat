package io.github.wookieboycot.characterchat

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Typeface
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView

/** A character's colors, texts and background, with the chat on top to show how it turns out. */
class LookActivity : Activity() {
    private lateinit var p: Person
    private lateinit var look: Look
    private lateinit var back: BackgroundView
    private lateinit var preview: LinearLayout
    private lateinit var form: Form
    private lateinit var colors: Wrap
    private lateinit var sliders: LinearLayout
    private var found = emptyList<Int>()

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        p = app.store.person(intent.getLongExtra("person", 0)) ?: return finish()
        look = Look(this, p.color)
        back = BackgroundView(this, look)
        preview = column(this).apply { setPadding(dp(14), dp(14), dp(14), dp(14)); gravity = Gravity.BOTTOM }
        val zoom = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(d: ScaleGestureDetector): Boolean { back.move(0f, 0f, d.scaleFactor); return true }
        })
        var x = 0f; var y = 0f; var fingers = 0
        val top = FrameLayout(this).apply {
            addView(back, FrameLayout.LayoutParams(FILL, FILL)); addView(preview, FrameLayout.LayoutParams(FILL, FILL)); clipToOutline = true; background = round(look.page, 0)
            contentDescription = "Preview of the chat. Drag to move the background, and pinch to zoom"
            setOnTouchListener { _, e ->
                zoom.onTouchEvent(e)
                val cx = (0 until e.pointerCount).sumOf { e.getX(it).toDouble() }.toFloat() / e.pointerCount; val cy = (0 until e.pointerCount).sumOf { e.getY(it).toDouble() }.toFloat() / e.pointerCount
                if (e.actionMasked == MotionEvent.ACTION_MOVE && fingers == e.pointerCount) back.move(cx - x, cy - y, 1f)
                x = cx; y = cy; fingers = if (e.actionMasked == MotionEvent.ACTION_POINTER_UP) 0 else e.pointerCount
                if (e.actionMasked == MotionEvent.ACTION_UP) change { copy(background = back.at) }
                true
            }
        }
        val body = column(this).apply { setPadding(dp(20), 0, dp(20), dp(32)) }
        form = Form(this, look, body)
        form.title("Color")
        colors = Wrap(this); body.addView(colors, lp(FILL, WRAP))
        form.title("Texts")
        form.choice(Bubble.entries.map { it.label }, { p.bubble.ordinal }) { change { copy(bubble = Bubble.entries[it]) } }
        form.choice(Lettering.entries.map { it.label }, { p.lettering.ordinal }) { change { copy(lettering = Lettering.entries[it]) } }
        form.title("Background", "Drag the preview to move the picture, and pinch to zoom. GIFs move, but stand still in power saver.")
        form.link("Choose a picture") { startActivityForResult(Intent(MediaStore.ACTION_PICK_IMAGES).setType("image/*"), 1) }
        sliders = column(this); body.addView(sliders)
        val more = Form(this, look, sliders)
        more.slider("Dim", 90, { "$it%" }, { p.background.dim }) { n -> change { copy(background = background.copy(dim = n)) } }
        more.slider("Blur", 40, { if (it == 0) "none" else "$it" }, { p.background.blur }) { n -> change { copy(background = background.copy(blur = n)) } }
        more.link("Use it for everyone without their own") { app.prefs.background = p.background; app.changed(); tell("Characters without their own background now use this one.") }
        more.link("Remove the picture") { change { copy(background = Background()) }; found = emptyList(); refresh() }
        form.title("Other backgrounds", "These take over when it's their time. Dim and blur stay the same.")
        for (s in Scene.entries) form.link(s.label, { if (s in p.scenes) "Has its own picture" else when (s) { Scene.NIGHT -> "Not set. From 8 PM to 6 AM"; Scene.RAIN, Scene.SNOW -> "Not set. Uses the weather from Settings"; else -> "Not set. Goes by their last texts" } }) {
            if (s !in p.scenes) pick(10 + s.ordinal) else android.app.AlertDialog.Builder(this).setItems(arrayOf("Change the picture", "Remove it")) { _, i -> if (i == 0) pick(10 + s.ordinal) else { change { copy(scenes = scenes - s) }; refresh() } }.show()
        }
        form.link("A different picture each day", { if (p.extra.isEmpty()) "Add pictures that take turns with the main one" else "${p.extra.size} more. Tap to add or remove" }) {
            if (p.extra.isEmpty()) pick(2) else android.app.AlertDialog.Builder(this).setItems(arrayOf("Add a picture", "Remove the last one", "Remove all")) { _, i -> if (i == 0) pick(2) else { change { copy(extra = if (i == 1) extra.dropLast(1) else emptyList()) }; refresh() } }.show()
        }
        form.title("Mood")
        form.switch("Mood glow", "A color around their picture that follows how their last texts sound", { p.glow }) { change { copy(glow = it) } }
        form.onRefresh { sliders.visibility = if (p.background.file.isEmpty()) View.GONE else View.VISIBLE; more.refresh() }
        show(column(this).apply {
            addView(row(context).apply {
                setPadding(dp(6), dp(4), dp(20), dp(4))
                addView(label("‹", 34, look.text).apply { gravity = Gravity.CENTER; contentDescription = "Back"; includeFontPadding = false; background = press(round(look.page, 24), look); setOnClickListener { finish() } }, lp(dp(48), dp(48)))
                addView(label("Colors and background", 21, look.text, true), lp(0, WRAP, 1f, left = dp(6)))
            })
            addView(top, lp(FILL, 0, 0.5f)); addView(View(context).apply { setBackgroundColor(look.line) }, lp(FILL, 1))
            addView(ScrollView(context).apply { addView(body) }, lp(FILL, 0, 1f))
        }, look)
        refresh(); suggest()
    }

    private fun change(how: Person.() -> Person) {
        val old = p.color
        p = (app.store.person(p.id) ?: return).how(); app.store.save(p); app.changed()
        if (p.color != old) recreate() else draw()
    }

    private fun pick(code: Int) = startActivityForResult(Intent(MediaStore.ACTION_PICK_IMAGES).setType("image/*"), code)

    private fun refresh() { form.refresh(); draw() }

    private fun draw() {
        back.show(if (p.background.file.isNotEmpty()) p.background else app.prefs.background)
        preview.removeAllViews()
        fun text(t: String, mine: Boolean) = preview.addView(label(t, 16, if (mine) android.graphics.Color.WHITE else look.text).apply {
            setPadding(dp(15), dp(9), dp(15), dp(10)); typeface = Typeface.create(p.lettering.family, Typeface.NORMAL); background = bubble(p, mine, true, true, look)
        }, lp(WRAP, WRAP, top = dp(8)).apply { gravity = if (mine) Gravity.END else Gravity.START })
        text("how does this look?", false); text("love it", true)
        colors.removeAllViews()
        for ((i, c) in (found + Colors.basic).distinct().withIndex()) colors.addView(label("", 12, look.text).apply {
            minWidth = dp(44); minHeight = dp(44)
            background = round(c, 22).apply { if (c == p.color) setStroke(dp(4), look.text) }
            contentDescription = (if (i < found.size) "Color from your picture" else "Color ${i - found.size + 1}") + if (c == p.color) ", in use" else ""
            setOnClickListener { change { copy(color = c) } }
        })
    }

    /** Puts colors from the picture first. */
    private fun suggest() = app.pictures.load(p.background.file) { b ->
        if (b == null) return@load
        val small = Bitmap.createScaledBitmap(b, 32, 32, true)
        found = Colors.from(IntArray(1024).also { small.getPixels(it, 0, 32, 0, 0, 32, 32) }); draw()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        super.onActivityResult(code, result, data)
        app.pictures.addBackground(data?.data ?: return) { n -> if (n == null) tell("That picture couldn't be opened.") else { change { when (code) { 1 -> copy(background = Background(n)); 2 -> copy(extra = extra + Background(n)); else -> copy(scenes = scenes + (Scene.entries[code - 10] to Background(n))) } }; refresh(); if (code == 1) suggest() } }
    }

    companion object { fun intent(c: Context, person: Long): Intent = Intent(c, LookActivity::class.java).putExtra("person", person) }
}
