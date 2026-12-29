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
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.text.format.DateFormat
import android.text.format.DateUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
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
    private val rows = Rows()
    private val refresh = { update() }

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        look = Look(this)
        nameView = label("", 18, look.text, true); status = label("", 13, look.soft)
        faceHolder = LinearLayout(this)
        val header = row(this).apply {
            setPadding(dp(16), dp(8), dp(8), dp(10))
            addView(row(context).apply {
                addView(faceHolder)
                addView(column(context).apply { addView(nameView); addView(status) }, lp(0, WRAP, 1f, left = dp(12)))
                contentDescription = "Open character"
                background = press(round(look.page, 16), look)
                setOnClickListener { startActivity(Intent(context, PersonActivity::class.java)) }
            }, lp(0, WRAP, 1f))
            addView(icon(R.drawable.ic_settings, "Settings", look.soft) { startActivity(Intent(context, SettingsActivity::class.java)) }, lp(dp(48), dp(48)))
        }
        list = ListView(this).apply {
            divider = null; selector = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT); isVerticalScrollBarEnabled = false
            transcriptMode = ListView.TRANSCRIPT_MODE_NORMAL; isStackFromBottom = true; clipToPadding = false
            setPadding(dp(12), dp(8), dp(12), dp(8)); adapter = rows
            setOnItemLongClickListener { v, _, at, _ -> (rows.items[at] as? Row.Bubble)?.let { v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); menu(it.m) }; true }
        }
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
            addView(list, lp(FILL, 0, 1f))
            addView(banner, lp(FILL, WRAP, left = dp(12), right = dp(12), bottom = dp(6)))
            addView(row(context).apply {
                gravity = Gravity.BOTTOM; setPadding(dp(12), dp(4), dp(12), dp(10))
                addView(input, lp(0, WRAP, 1f)); addView(send, lp(dp(48), dp(48), left = dp(8)))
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
        app.listen(refresh); update()
        getSystemService(NotificationManager::class.java).cancel(Brain.REPLY_NOTE)
        app.updater.checkQuietly()
        // A text that never got its answer, for example because the phone restarted.
        if (app.brain.state is BrainState.Off && rows.messages.lastOrNull()?.fromMe == true) ask()
    }
    override fun onStop() { super.onStop(); app.ignore(refresh) }

    private fun update() {
        person = app.store.person(1)
        nameView.text = person.name
        if (faceHolder.tag != person.name) { faceHolder.tag = person.name; faceHolder.removeAllViews(); faceHolder.addView(face(person.name, 42, look), lp(dp(42), dp(42))) }
        val s = app.brain.state
        val model = app.brain.model
        status.text = when (s) {
            is BrainState.Writing -> "typing…"
            is BrainState.Loading -> "waking up… ${(s.done * 100).toInt()}%"
            is BrainState.Problem -> "can't reply right now"
            is BrainState.On -> "online"
            is BrainState.Off -> if (model == null) "needs a model" else "resting until you text"
        }
        val update = app.updater.state
        val (text, tap) = when {
            s is BrainState.Problem -> s.why to { app.brain.clearProblem(); ask(true) }
            model == null -> noModelText() to { startActivity(Intent(this, SettingsActivity::class.java)) }
            update is UpdateState.Found -> "Version ${update.update.name} is ready. Tap to see what's new" to { startActivity(Intent(this, SettingsActivity::class.java)) }
            else -> null to {}
        }
        banner.visibility = if (text == null) View.GONE else View.VISIBLE
        banner.text = text; banner.setOnClickListener { tap() }
        rows.set(app.store.messages(1), s is BrainState.Writing)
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
        app.store.add(1, true, t)
        update(); list.setSelection(rows.count - 1)
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED && app.brain.model != null) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        ask()
    }

    private fun ask(force: Boolean = false) { if (app.brain.model != null) app.brain.reply(1, force) }

    private fun menu(m: Message) {
        val names = mutableListOf("Copy", "Edit", "Delete")
        if (app.brain.model != null) names += "Get a new reply"
        AlertDialog.Builder(this).setItems(names.toTypedArray()) { _, i ->
            when (names[i]) {
                "Copy" -> getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Text", m.text))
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
        val go = { app.brain.stop(); if (at < all.size) app.store.deleteFrom(1, all[at].id); update(); app.main.postDelayed({ ask() }, 150); Unit }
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
                text = DateUtils.getRelativeTimeSpanString(r.time, System.currentTimeMillis(), DateUtils.DAY_IN_MILLIS, DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_SHOW_DATE)
            }
            is Row.Typing -> old ?: LinearLayout(this@ChatActivity).apply {
                setPadding(0, dp(6), 0, dp(4)); contentDescription = "${person.name} is typing"
                addView(TypingView(context, look.soft).apply { background = round(look.theirs, 20) }, lp(WRAP, WRAP))
            }
            is Row.Bubble -> (old ?: bubble()).also { fill(it as LinearLayout, r) }
        }

        private fun bubble() = column(this@ChatActivity).apply {
            addView(label("", 16.5f, look.text).apply { setPadding(dp(15), dp(9), dp(15), dp(10)); setLineSpacing(0f, 1.08f) }, lp(WRAP, WRAP))
            addView(label("", 11.5f, look.soft).apply { setPadding(dp(8), dp(3), dp(8), dp(2)) }, lp(WRAP, WRAP))
        }

        private fun fill(v: LinearLayout, r: Row.Bubble) {
            val text = v.getChildAt(0) as TextView; val time = v.getChildAt(1) as TextView
            v.gravity = if (r.m.fromMe) Gravity.END else Gravity.START
            v.setPadding(0, if (r.first) dp(8) else dp(2), 0, 0)
            text.text = r.m.text; text.maxWidth = (resources.displayMetrics.widthPixels * 0.76f).toInt()
            text.setTextColor(if (r.m.fromMe) Color.WHITE else look.text)
            val big = dp(20).toFloat(); val small = dp(6).toFloat()
            val top = if (r.first) big else small; val bottom = if (r.last) big else small
            // Corners go clockwise from the top left. The side that faces its sender is tighter inside a group.
            val c = if (r.m.fromMe) floatArrayOf(big, big, top, top, bottom, bottom, big, big) else floatArrayOf(top, top, big, big, big, big, bottom, bottom)
            text.background = GradientDrawable().apply { setColor(if (r.m.fromMe) look.mine else look.theirs); cornerRadii = c }
            time.visibility = if (r.last) View.VISIBLE else View.GONE
            time.text = DateFormat.getTimeFormat(this@ChatActivity).format(java.util.Date(r.m.time))
            v.contentDescription = "${if (r.m.fromMe) "You" else person.name}: ${r.m.text}, ${DateFormat.getTimeFormat(this@ChatActivity).format(java.util.Date(r.m.time))}"
            text.animate().cancel(); text.scaleX = 1f; text.scaleY = 1f; text.alpha = 1f
            if (r.m.id > shown) {
                shown = r.m.id
                text.scaleX = 0.85f; text.scaleY = 0.85f; text.alpha = 0f
                text.post { text.pivotX = if (r.m.fromMe) text.width.toFloat() else 0f; text.pivotY = text.height.toFloat() }
                text.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(220).setInterpolator(android.view.animation.OvershootInterpolator(1.6f)).start()
            }
        }
    }
}
