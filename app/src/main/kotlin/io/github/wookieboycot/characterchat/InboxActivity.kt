package io.github.wookieboycot.characterchat

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** All the chats, like a texts inbox. */
class InboxActivity : Activity() {
    private lateinit var look: Look
    private lateinit var body: LinearLayout
    private lateinit var banner: TextView
    private var shown: Any? = null
    private val refresh = { update() }

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        look = Look(this)
        body = column(this).apply { setPadding(0, dp(4), 0, dp(96)) }
        banner = label("", 14, look.warnText).apply { background = press(round(look.warn, 16), look); setPadding(dp(16), dp(12), dp(16), dp(12)); visibility = View.GONE }
        val top = row(this).apply {
            setPadding(dp(20), dp(10), dp(8), dp(8))
            addView(label("Chats", 28, look.text, true), lp(0, WRAP, 1f))
            addView(ImageButton(context).apply {
                setImageResource(R.drawable.ic_settings); setColorFilter(look.soft); contentDescription = "Settings"; background = press(round(look.page, 24), look)
                setOnClickListener { startActivity(Intent(context, SettingsActivity::class.java)) }
            }, lp(dp(48), dp(48)))
        }
        val plus = ImageButton(this).apply {
            setImageResource(R.drawable.ic_add); setColorFilter(Color.WHITE); contentDescription = "New character"; background = press(round(look.mine, 28), look); elevation = dp(4).toFloat()
            setOnClickListener { add() }
        }
        show(column(this).apply {
            addView(top); addView(banner, lp(FILL, WRAP, left = dp(16), right = dp(16), bottom = dp(8)))
            addView(FrameLayout(context).apply {
                addView(ScrollView(context).apply { addView(body); isFillViewport = true })
                addView(plus, FrameLayout.LayoutParams(dp(56), dp(56), Gravity.END or Gravity.BOTTOM).apply { setMargins(0, 0, dp(20), dp(20)) })
            }, lp(FILL, 0, 1f))
        }, look)
        app.pictures.tidy()
    }

    override fun onStart() { super.onStart(); app.listen(refresh); update(); app.updater.checkQuietly() }
    override fun onStop() { super.onStop(); app.ignore(refresh) }

    private fun update() {
        val u = app.updater.state
        val active = app.downloads.active
        val text = when {
            app.brain.closedFor != null -> app.brain.closedFor
            active != null -> (app.downloads.state(active) as? DownloadState.Running)?.let { "Downloading ${active.name}: ${it.done * 100 / it.total.coerceAtLeast(1)}%" } ?: "Checking ${active.name}…"
            app.brain.model == null -> "Your characters need an AI model before they can reply. Tap to pick one"
            u is UpdateState.Found -> "Version ${u.update.name} is ready. Tap to see what's new"
            else -> null
        }
        banner.visibility = if (text == null) View.GONE else View.VISIBLE; banner.text = text
        banner.setOnClickListener { app.brain.closedFor = null; startActivity(Intent(this, SettingsActivity::class.java)) }
        val chats = app.store.inbox()
        val status = chats.map { app.brain.status(it.person).text }
        if (shown == chats to status) return
        shown = chats to status
        body.removeAllViews()
        chats.forEachIndexed { i, c -> body.addView(line(c, status[i])) }
        if (chats.isEmpty()) body.addView(label("No characters yet. Tap + to make one.", 16, look.soft).apply { gravity = Gravity.CENTER; setPadding(dp(32), dp(80), dp(32), 0) })
    }

    private fun line(c: Chat, status: String): View {
        val p = c.person; val new = c.unread > 0
        val busy = status == "typing…" || status.startsWith("will reply")
        val under = if (busy) status else c.last?.let { (if (it.fromMe) "You: " else "") + it.text } ?: "No texts yet"
        return row(this).apply {
            setPadding(dp(16), dp(11), dp(20), dp(11)); background = press(round(look.page, 0), look)
            addView(face(p, 54), lp(dp(54), dp(54)))
            addView(column(context).apply {
                addView(row(context).apply {
                    addView(label(p.name, 17, look.text, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, lp(0, WRAP, 1f))
                    if (p.pinned) addView(label("Pinned", 12, look.soft), lp(WRAP, WRAP, right = dp(8)))
                    c.last?.let { addView(label(whenSent(it.time), 12.5f, if (new) look.accent else look.soft, new)) }
                })
                addView(row(context).apply {
                    addView(label(under, 15, if (busy) look.accent else if (new) look.text else look.soft).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END; if (new) typeface = Typeface.DEFAULT_BOLD }, lp(0, WRAP, 1f))
                    if (new) addView(label("${c.unread}", 12, Color.WHITE, true).apply { gravity = Gravity.CENTER; background = round(p.color, 11); minWidth = dp(22); minHeight = dp(22); setPadding(dp(6), 0, dp(6), 0) }, lp(WRAP, WRAP, left = dp(10)))
                }, lp(FILL, WRAP, top = dp(2)))
            }, lp(0, WRAP, 1f, left = dp(14)))
            contentDescription = "${p.name}. $under" + if (new) ". ${c.unread} new" else ""
            setOnClickListener { startActivity(ChatActivity.intent(context, p.id)) }
            setOnLongClickListener { menu(p); true }
        }
    }

    private fun whenSent(t: Long): CharSequence = when {
        DateUtils.isToday(t) -> android.text.format.DateFormat.getTimeFormat(this).format(java.util.Date(t))
        System.currentTimeMillis() - t < 6 * DateUtils.DAY_IN_MILLIS -> DateUtils.formatDateTime(this, t, DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_ABBREV_WEEKDAY)
        else -> DateUtils.formatDateTime(this, t, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH)
    }

    private fun menu(p: Person) {
        val names = arrayOf(if (p.pinned) "Unpin" else "Pin to the top", "Edit character", "Make a copy", "Delete")
        AlertDialog.Builder(this).setTitle(p.name).setItems(names) { _, i ->
            when (i) {
                0 -> { app.store.save(p.copy(pinned = !p.pinned)); update() }
                1 -> startActivity(PersonActivity.intent(this, p.id))
                2 -> { app.store.create(p.copy(name = "${p.name} 2".take(40), pinned = false)); update() }
                3 -> ask("Delete ${p.name}, with the whole chat? It can't be undone.", "Delete") { if (app.brain.writingAs == p.id) app.brain.stop(); app.store.remove(p.id); update() }
            }
        }.show()
    }

    private fun add() {
        AlertDialog.Builder(this).setItems(arrayOf("Make a new character", "Import a character card")) { _, i ->
            if (i == 0) startActivity(Intent(this, SetupActivity::class.java))
            else startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/png", "application/json", "text/plain", "application/octet-stream")), 1)
        }.show()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        super.onActivityResult(code, result, data)
        val uri = data?.data ?: return
        val file = runCatching { contentResolver.openInputStream(uri)!!.use { it.readNBytes(Cards.MOST_BYTES + 1) } }.getOrElse { return tell("That file couldn't be opened.") }
        val c = try { Cards.read(file) } catch (e: IllegalArgumentException) { return tell("${e.message}.") }
        val id = app.store.create(Person(name = c.name, about = c.about, story = c.story, style = c.style, opening = c.opening, color = Colors.basic[(app.store.people().size) % Colors.basic.size]))
        if (c.isPicture) app.pictures.add(file, 512) { n -> if (n != null) app.store.person(id)?.let { app.store.save(it.copy(face = n)); update() } }
        update()
        startActivity(PersonActivity.intent(this, id))
    }
}
