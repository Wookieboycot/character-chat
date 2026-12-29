package io.github.wookieboycot.characterchat

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.text.format.DateFormat
import android.text.format.DateUtils
import android.view.GestureDetector
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView

class ChatActivity : Activity() {
    private lateinit var look: Look
    private lateinit var list: ListView
    private lateinit var input: EditText
    private lateinit var send: ImageButton
    private lateinit var nameView: TextView
    private lateinit var status: TextView
    private lateinit var banner: TextView
    private lateinit var faceHolder: LinearLayout
    private lateinit var person: Person
    private lateinit var back: BackgroundView
    private lateinit var quote: TextView
    private lateinit var learned: LinearLayout
    private var fresh = emptyList<Note>()
    private var answering: Message? = null
    private var mic: ImageButton? = null
    private var before = "" // what was typed before speaking
    private val listener = Listener(this, { t -> input.setText((before + " " + t).trim()); input.setSelection(input.text.length) }, { e -> mic?.setColorFilter(look.soft); if (e != null && !isDestroyed) tell(e) })
    private var heard = -1L // the newest text that was read aloud
    private val clock = object : Runnable { override fun run() { update(); app.main.postDelayed(this, 20_000) } }
    private val rows = Rows()
    private val refresh = { update() }

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        person = app.store.person(intent.getLongExtra("person", 1)) ?: return finish()
        look = Look(this, person.color)
        if (isTaskRoot) onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT) { leave() }
        nameView = label("", 18, look.text, true); status = label("", 13, look.soft)
        faceHolder = LinearLayout(this)
        val header = row(this).apply {
            setPadding(dp(6), dp(8), dp(8), dp(10))
            addView(label("‹", 34, look.text).apply {
                gravity = Gravity.CENTER; contentDescription = "All chats"; includeFontPadding = false
                background = press(round(look.page, 24), look); setOnClickListener { leave() }
            }, lp(dp(40), dp(48)))
            addView(row(context).apply {
                addView(faceHolder)
                addView(column(context).apply { addView(nameView); addView(status) }, lp(0, WRAP, 1f, left = dp(12)))
                contentDescription = "Open character"
                background = press(round(look.page, 16), look)
                setOnClickListener { startActivity(PersonActivity.intent(context, person.id)) }
                sideways(this) { step -> nextPerson(step) }
            }, lp(0, WRAP, 1f))
            addView(icon(R.drawable.ic_look, "Colors and background", look.soft) { startActivity(LookActivity.intent(context, person.id)) }, lp(dp(48), dp(48)))
        }
        list = ListView(this).apply {
            divider = null; selector = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT); isVerticalScrollBarEnabled = false
            transcriptMode = ListView.TRANSCRIPT_MODE_NORMAL; isStackFromBottom = true; clipToPadding = false
            setPadding(dp(12), dp(8), dp(12), dp(8)); adapter = rows
        }
        quote = label("", 14, look.soft).apply {
            background = press(round(look.theirs, 14), look); setPadding(dp(14), dp(9), dp(14), dp(9)); maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
            visibility = View.GONE; setOnClickListener { answer(null) }
        }
        learned = row(this).apply { background = round(look.theirs, 14); setPadding(dp(14), dp(2), dp(4), dp(2)); visibility = View.GONE }
        back = BackgroundView(this, look)
        banner = label("", 14, look.warnText).apply { background = press(round(look.warn, 16), look); setPadding(dp(16), dp(12), dp(16), dp(12)); visibility = View.GONE; maxLines = 6 }
        input = EditText(this).apply {
            hint = "Text message"; setHintTextColor(look.soft); setTextColor(look.text); textSize = 17f; maxLines = 6
            background = round(look.theirs, 24); setPadding(dp(18), dp(12), dp(18), dp(12)); minHeight = dp(48)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
            imeOptions = android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            saveEnabled(this)
        }
        send = icon(R.drawable.ic_send, "Send", Color.WHITE) { send() }.apply { background = press(round(look.mine, 24), look) }
        show(column(this).apply {
            addView(header)
            addView(View(context).apply { setBackgroundColor(look.line) }, lp(FILL, 1))
            addView(FrameLayout(context).apply { addView(back, FrameLayout.LayoutParams(FILL, FILL)); addView(list, FrameLayout.LayoutParams(FILL, FILL)) }, lp(FILL, 0, 1f))
            addView(learned, lp(FILL, WRAP, left = dp(12), top = dp(6), right = dp(12)))
            addView(quote, lp(FILL, WRAP, left = dp(12), top = dp(6), right = dp(12)))
            addView(banner, lp(FILL, WRAP, left = dp(12), right = dp(12), top = dp(6)))
            addView(row(context).apply {
                gravity = Gravity.BOTTOM; setPadding(dp(12), dp(6), dp(12), dp(10))
                addView(input, lp(0, WRAP, 1f))
                if (Listener.possible(this@ChatActivity)) mic = icon(R.drawable.ic_mic, "Speak", look.soft) { listen() }.also { addView(it, lp(dp(44), dp(48), left = dp(4))) }
                addView(send, lp(dp(48), dp(48), left = dp(8)))
            })
        }, look)
    }

    private fun saveEnabled(v: View) { v.id = android.R.id.edit; v.isSaveEnabled = true }

    private fun icon(picture: Int, name: String, color: Int, onTap: () -> Unit) = ImageButton(this).apply {
        setImageResource(picture); setColorFilter(color); contentDescription = name; background = press(round(look.page, 24), look)
        setOnClickListener { onTap() }
    }

    override fun onStart() {
        super.onStart()
        if (isFinishing) return
        app.listen(refresh); clock.run()
        app.updater.checkQuietly()
    }
    override fun onStop() { super.onStop(); listener.end(null); app.ignore(refresh); app.main.removeCallbacks(clock) }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        if (i.getLongExtra("person", 1) != person.id) { setIntent(i); recreate() }
    }

    /** A notification opens a chat by itself, so there may be no inbox underneath. */
    private fun leave() { if (isTaskRoot) startActivity(Intent(this, InboxActivity::class.java)); finish() }

    private fun nextPerson(step: Int) {
        val all = app.store.inbox().map { it.person.id }
        if (all.size < 2) return
        startActivity(intent(this, all[(all.indexOf(person.id) + step + all.size) % all.size]).setFlags(0))
        overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, if (step > 0) R.anim.from_right else R.anim.from_left, if (step > 0) R.anim.to_left else R.anim.to_right)
        finish()
    }

    private fun update() {
        if (!app.lock.open) return
        val old = person
        person = app.store.person(person.id) ?: return finish()
        if (person.color != old.color || person.lettering != old.lettering || person.bubble != old.bubble) return recreate()
        nameView.text = person.name
        val messages = app.store.messages(person.id)
        val feels = Mood.of(messages.filter { !it.fromMe }.map { it.text }); val mood = if (person.glow) feels else null
        val key = person.name + person.face + mood
        if (faceHolder.tag != key) { faceHolder.tag = key; faceHolder.removeAllViews(); faceHolder.addView(glowing(person, 42, mood)); faceHolder.contentDescription = mood?.let { "Seems ${it.label}" } }
        back.show(Scenes.now(app, person, feels)) { rows.notifyDataSetChanged() }
        val s = app.brain.state
        val now = app.brain.status(person)
        status.text = now.text + if (now.canHurry) " · tap to hurry" else ""
        status.setTextColor(if (now.canHurry) look.accent else look.soft)
        if (now.canHurry) status.setOnClickListener { ask() } else { status.setOnClickListener(null); status.isClickable = false }
        val stuck = person.answered < (messages.lastOrNull { it.fromMe }?.id ?: 0)
        val (text, tap) = when {
            s is BrainState.Problem && stuck -> s.why to { app.brain.clearProblem(); ask(true) }
            app.brain.modelFor(person) == null -> noModelText() to { startActivity(Intent(this, SettingsActivity::class.java)) }
            else -> null to {}
        }
        banner.visibility = if (text == null) View.GONE else View.VISIBLE
        banner.text = text; banner.setOnClickListener { tap() }
        val new = app.store.notes(person.id).filter { it.fresh }
        if (new != fresh) { fresh = new; showLearned() }
        rows.set(messages, app.brain.writingAs == person.id && s is BrainState.Writing)
        val newest = messages.lastOrNull()?.id ?: 0
        if (person.reads && heard >= 0) for (m in messages.filter { !it.fromMe && it.id > heard }) app.voice.say(person, m.text, true)
        heard = newest
        app.store.seen(person.id)
        getSystemService(NotificationManager::class.java).cancel(Brain.REPLY_NOTE + person.id.toInt())
    }

    /** Says what was just remembered, with a way to take it back. */
    private fun showLearned() {
        learned.removeAllViews()
        learned.visibility = if (fresh.isEmpty()) View.GONE else View.VISIBLE
        if (fresh.isEmpty()) return
        val one = fresh.singleOrNull()
        val text = if (one != null) "${person.name} will remember: ${NotebookActivity.short(one.text)}" else "${person.name} remembered ${fresh.size} new things"
        fun small(t: String, about: String, go: () -> Unit) = learned.addView(label(t, 14, look.accent, true).apply { gravity = Gravity.CENTER; minHeight = dp(48); minWidth = dp(48); setPadding(dp(8), 0, dp(8), 0); contentDescription = about; setOnClickListener { go() } })
        learned.addView(label(text, 14, look.text).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }, lp(0, WRAP, 1f))
        if (one != null) small("Undo", "Don't remember this") { app.store.forget(one.id); update() }
        small(if (one != null) "Fix" else "See", "Open the notebook") { startActivity(NotebookActivity.intent(this, person.id)) }
        small("✕", "Hide") { app.store.notFresh(person.id); update() }
    }

    /** The next text goes out as a reply to [m]. */
    private fun answer(m: Message?) {
        answering = m
        quote.visibility = if (m == null) View.GONE else View.VISIBLE
        if (m != null) {
            quote.text = "Replying to ${if (m.fromMe) "yourself" else person.name}: ${m.text}"; quote.contentDescription = "${quote.text}. Tap to cancel"
            input.requestFocus(); getSystemService(android.view.inputmethod.InputMethodManager::class.java).showSoftInput(input, 0)
        }
    }

    private fun react(m: Message, with: String) {
        list.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        app.store.react(m.id, if (m.reaction == with) "" else with); update()
    }

    private fun noModelText(): String {
        val m = app.downloads.active ?: return "${person.name} needs an AI model before they can reply. Tap to pick one"
        val s = app.downloads.state(m)
        return when (s) {
            is DownloadState.Running -> "Downloading ${m.name}: ${s.done * 100 / s.total.coerceAtLeast(1)}%"
            is DownloadState.Checking -> "Checking ${m.name}…"
            else -> "Getting ${m.name} ready…"
        }
    }

    private fun send() {
        val t = input.text.toString().trim()
        if (t.isEmpty()) return
        input.text.clear()
        send.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        app.store.notFresh(person.id)
        app.store.add(person.id, true, t, answering?.id ?: 0)
        if (person.learns) for ((kind, note) in Notebook.asked(t)) app.store.remember(person.id, kind, note, true)
        answer(null)
        update(); list.setSelection(rows.count - 1)
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED && app.brain.model != null) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        app.brain.poke()
    }

    private fun listen() {
        if (listener.on) return listener.finish()
        if (!Phone.has(this, Manifest.permission.RECORD_AUDIO)) return requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 2)
        before = input.text.toString(); mic?.setColorFilter(look.accent); app.voice.stop(); listener.start()
    }
    override fun onRequestPermissionsResult(code: Int, names: Array<out String>, results: IntArray) { if (code == 2 && results.firstOrNull() == PackageManager.PERMISSION_GRANTED) listen() }

    private fun ask(force: Boolean = false) { if (app.brain.modelFor(person) != null) app.brain.reply(person.id, force) }

    private fun menu(m: Message) {
        val names = mutableListOf("React", "Reply", "Copy", "Read aloud", "Edit", "Delete")
        if (app.brain.modelFor(person) != null) names += "Get a new reply"
        AlertDialog.Builder(this).setItems(names.toTypedArray()) { _, i ->
            when (names[i]) {
                "React" -> AlertDialog.Builder(this).setItems(REACTIONS) { _, r -> react(m, REACTIONS[r]) }.show()
                "Reply" -> answer(m)
                "Copy" -> getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Text", m.text))
                "Read aloud" -> app.voice.say(person, m.text) { if (!isDestroyed) tell(NO_VOICE) }
                "Edit" -> edit(m)
                "Delete" -> { app.store.delete(m.id); update() }
                else -> again(m)
            }
        }.show()
    }

    private fun edit(m: Message) {
        val box = EditText(this).apply { setText(m.text); setSelection(m.text.length) }
        val holder = LinearLayout(this).apply { setPadding(dp(20), dp(12), dp(20), 0); addView(box, lp(FILL, WRAP)) }
        AlertDialog.Builder(this).setTitle("Edit text").setView(holder).setNegativeButton("Cancel", null).setPositiveButton("Save") { _, _ ->
            val t = box.text.toString().trim()
            if (t.isNotEmpty()) { app.store.edit(m.id, t); update() }
        }.show()
    }

    /** Removes the reply around [m], and everything after it, then writes a new one. */
    private fun again(m: Message) {
        val all = rows.messages
        var at = all.indexOfFirst { it.id == m.id }
        if (at < 0) return
        if (m.fromMe) { while (at + 1 < all.size && all[at + 1].fromMe) at++; at++ } else while (at > 0 && !all[at - 1].fromMe) at--
        if (at == 0) { AlertDialog.Builder(this).setMessage("This is how the chat starts, so there is nothing to reply to yet.").setPositiveButton("OK", null).show(); return }
        val go = {
            app.brain.stop()
            if (at < all.size) app.store.deleteFrom(person.id, all[at].id)
            // Everything since the reply before this one is waiting for an answer again.
            app.store.answered(person.id, all.take(at).lastOrNull { !it.fromMe }?.id ?: 0)
            update(); ask()
        }
        val later = all.drop(at).count { it.fromMe }
        if (later == 0) go() else AlertDialog.Builder(this).setMessage("This also deletes everything after it, including $later of your texts.")
            .setNegativeButton("Cancel", null).setPositiveButton("Delete and reply") { _, _ -> go() }.show()
    }

    private sealed interface Row {
        data class Day(val time: Long) : Row
        data class Bubble(val m: Message, val first: Boolean, val last: Boolean) : Row
        data object Typing : Row
    }

    private inner class Rows : BaseAdapter() {
        var items = emptyList<Row>(); private set
        var messages = emptyList<Message>(); private set
        private var shown = -1L // texts newer than this one pop in

        fun at(id: Long) = messages.firstOrNull { it.id == id }

        fun set(all: List<Message>, typing: Boolean) {
            messages = all
            val out = ArrayList<Row>(all.size + 8)
            for ((i, m) in all.withIndex()) {
                val before = all.getOrNull(i - 1); val after = all.getOrNull(i + 1)
                val newDay = before == null || !sameDay(before.time, m.time)
                if (newDay) out += Row.Day(m.time)
                fun joins(a: Message, b: Message) = a.fromMe == b.fromMe && b.time - a.time < 10 * 60_000 && sameDay(a.time, b.time)
                out += Row.Bubble(m, before == null || !joins(before, m), after == null || !joins(m, after))
            }
            if (typing) out += Row.Typing
            if (shown < 0) shown = all.lastOrNull()?.id ?: 0
            if (out != items) { items = out; notifyDataSetChanged() }
        }

        private fun sameDay(a: Long, b: Long): Boolean {
            val z = java.time.ZoneId.systemDefault()
            fun day(t: Long) = java.time.Instant.ofEpochMilli(t).atZone(z).toLocalDate()
            return day(a) == day(b)
        }

        override fun getCount() = items.size
        override fun getItem(i: Int) = items[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getViewTypeCount() = 3
        override fun getItemViewType(i: Int) = when (items[i]) { is Row.Day -> 0; is Row.Bubble -> 1; is Row.Typing -> 2 }

        override fun getView(i: Int, old: View?, parent: ViewGroup): View = when (val r = items[i]) {
            is Row.Day -> (old as? TextView ?: label("", 12, look.soft, true).apply { gravity = Gravity.CENTER; setPadding(0, dp(16), 0, dp(10)) }).apply {
                if (back.shows) setTextColor(look.text)
                text = DateUtils.getRelativeTimeSpanString(r.time, System.currentTimeMillis(), DateUtils.DAY_IN_MILLIS, DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_SHOW_DATE)
            }
            is Row.Typing -> old ?: LinearLayout(this@ChatActivity).apply {
                setPadding(0, dp(6), 0, dp(4)); contentDescription = "${person.name} is typing"
                addView(TypingView(context, look.soft).apply { background = round(look.theirs, 20) }, lp(WRAP, WRAP))
            }
            is Row.Bubble -> (old ?: bubble()).also { fill(it as LinearLayout, r) }
        }

        private fun bubble() = column(this@ChatActivity).apply {
            addView(label("", 13, look.soft).apply { setPadding(dp(10), 0, dp(10), dp(3)); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, lp(WRAP, WRAP))
            addView(label("", 16.5f, look.text).apply { setPadding(dp(15), dp(9), dp(15), dp(10)); setLineSpacing(0f, 1.08f); typeface = Typeface.create(person.lettering.family, Typeface.NORMAL) }, lp(WRAP, WRAP))
            addView(label("", 14, look.text).apply { setPadding(dp(8), dp(3), dp(8), dp(3)); background = round(look.page, 14) }, lp(WRAP, WRAP, left = dp(10), top = dp(-6), right = dp(10)))
            addView(label("", 11.5f, look.soft).apply { setPadding(dp(8), dp(3), dp(8), dp(2)) }, lp(WRAP, WRAP))
        }

        private fun fill(v: LinearLayout, r: Row.Bubble) {
            val about = v.getChildAt(0) as TextView; val text = v.getChildAt(1) as TextView; val reaction = v.getChildAt(2) as TextView; val time = v.getChildAt(3) as TextView
            val wide = (resources.displayMetrics.widthPixels * 0.76f).toInt()
            v.gravity = if (r.m.fromMe) Gravity.END else Gravity.START
            v.setPadding(0, if (r.first) dp(8) else dp(2), 0, 0)
            val to = if (r.m.answers == 0L) null else at(r.m.answers)
            about.visibility = if (to == null) View.GONE else View.VISIBLE; about.maxWidth = wide; about.text = "↩ ${to?.text}"
            text.text = r.m.text; text.maxWidth = wide
            text.setTextColor(if (r.m.fromMe) Color.WHITE else look.text)
            text.background = bubble(person, r.m.fromMe, r.first, r.last, look)
            reaction.text = r.m.reaction; reaction.visibility = if (r.m.reaction.isEmpty()) View.GONE else View.VISIBLE
            val clock = DateFormat.getTimeFormat(this@ChatActivity).format(java.util.Date(r.m.time))
            time.visibility = if (r.last) View.VISIBLE else View.GONE
            time.text = clock; val clear = if (back.shows) look.text else look.soft; time.setTextColor(clear); about.setTextColor(clear)
            v.contentDescription = "${if (r.m.fromMe) "You" else person.name}: ${r.m.text}, $clock" + if (r.m.reaction.isEmpty()) "" else ", reaction ${r.m.reaction}"
            touches(v, r.m)
            text.animate().cancel(); text.scaleX = 1f; text.scaleY = 1f; text.alpha = 1f
            if (r.m.id > shown) {
                shown = r.m.id
                text.scaleX = 0.85f; text.scaleY = 0.85f; text.alpha = 0f
                text.post { text.pivotX = if (r.m.fromMe) text.width.toFloat() else 0f; text.pivotY = text.height.toFloat() }
                text.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(220).setInterpolator(android.view.animation.OvershootInterpolator(1.6f)).start()
            }
        }

        /** Swipe to reply, double-tap for a heart, press and hold for everything else. */
        private fun touches(v: LinearLayout, m: Message) {
            v.translationX = 0f
            val g = GestureDetector(this@ChatActivity, object : GestureDetector.SimpleOnGestureListener() {
                override fun onDown(e: MotionEvent) = true
                override fun onDoubleTap(e: MotionEvent): Boolean { react(m, REACTIONS[0]); return true }
                override fun onLongPress(e: MotionEvent) { v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); menu(m) }
            })
            var startX = 0f; var startY = 0f; var sliding = false
            val slop = android.view.ViewConfiguration.get(this@ChatActivity).scaledTouchSlop
            v.setOnTouchListener { _, e ->
                g.onTouchEvent(e)
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { startX = e.rawX; startY = e.rawY; sliding = false }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = e.rawX - startX
                        if (!sliding && dx > slop * 1.5f && dx > 2 * kotlin.math.abs(e.rawY - startY)) { sliding = true; list.requestDisallowInterceptTouchEvent(true); g.onTouchEvent(MotionEvent.obtain(e).apply { action = MotionEvent.ACTION_CANCEL }) }
                        if (sliding) { val was = v.translationX; v.translationX = (dx - slop).coerceIn(0f, dp(72).toFloat()); if (was < dp(56) && v.translationX >= dp(56)) v.performHapticFeedback(HapticFeedbackConstants.GESTURE_THRESHOLD_ACTIVATE) }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (sliding) { if (e.actionMasked == MotionEvent.ACTION_UP && v.translationX >= dp(56)) answer(m); v.animate().translationX(0f).setDuration(150).start(); sliding = false }
                }
                true
            }
            v.setOnClickListener(null)
            v.accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(h: View, i: android.view.accessibility.AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(h, i); i.addAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(android.R.id.edit, "Open the menu"))
                }
                override fun performAccessibilityAction(h: View, a: Int, b: Bundle?): Boolean { if (a == android.R.id.edit) { menu(m); return true }; return super.performAccessibilityAction(h, a, b) }
            }
        }
    }

    companion object {
        const val NO_VOICE = "Your phone has no offline voice for your language yet. You can get one in the phone's settings, under Text-to-speech."
        private val REACTIONS = arrayOf("❤️", "👍", "👎", "😂", "😮", "😢")
        fun intent(c: android.content.Context, person: Long): Intent = Intent(c, ChatActivity::class.java).putExtra("person", person).setData(android.net.Uri.parse("chat:$person")).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }
}

/** Calls [go] with 1 or -1 when somebody swipes over [v]. Taps still work. */
fun sideways(v: View, go: (Int) -> Unit) {
    val g = GestureDetector(v.context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onFling(a: MotionEvent?, b: MotionEvent, x: Float, y: Float): Boolean {
            if (a == null || kotlin.math.abs(b.x - a.x) < v.context.dp(48) || kotlin.math.abs(x) < kotlin.math.abs(y)) return false
            go(if (x < 0) 1 else -1); return true
        }
    })
    v.setOnTouchListener { _, e -> if (g.onTouchEvent(e)) { v.isPressed = false; true } else false }
}
