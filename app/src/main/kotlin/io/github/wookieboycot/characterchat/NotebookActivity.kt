package io.github.wookieboycot.characterchat

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout

/** What a character remembers, as cards that can be fixed, pinned or thrown away. */
class NotebookActivity : Activity() {
    private var id = 0L
    private lateinit var look: Look
    private lateinit var cards: LinearLayout
    private lateinit var form: Form
    private var shown: List<Note>? = null
    private val refresh = { update() }

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        id = intent.getLongExtra("person", 0)
        val p = app.store.person(id) ?: return finish()
        look = Look(this, p.color)
        val body = page("${p.name}'s notebook", look)
        form = Form(this, look, body)
        form.note { "Only ${p.name} knows what's in here. It never leaves your phone." }
        form.switch("Learns from your chats", "Writes notes after you leave the app, or while charging in power saver", { app.store.person(id)?.learns == true }) { on -> app.store.person(id)?.let { app.store.save(it.copy(learns = on)) }; app.brain.settle() }
        form.link("Learn from the chat now", { waiting() }) { learnNow() }
        form.link("Add a note yourself") { edit(null) }
        cards = column(this); body.addView(cards)
        body.addView(button("Forget everything", look) { ask("${p.name} forgets everything in this notebook. The chat stays. It can't be undone.", "Forget") { app.store.forgetAll(id); app.changed() } }, lp(FILL, WRAP, top = dp(28)))
    }

    override fun onStart() { super.onStart(); if (isFinishing) return; app.listen(refresh); update() }
    override fun onStop() { super.onStop(); app.ignore(refresh); if (shown != null) app.store.notFresh(id) }

    private fun waiting(): String {
        val p = app.store.person(id) ?: return ""
        if (app.brain.state is BrainState.Learning) return "Reading the chat…"
        val n = app.store.unlearned(p).size
        return if (n == 0) "Everything is already read" else if (n == 1) "1 text hasn't been read yet" else "$n texts haven't been read yet"
    }

    private fun learnNow() {
        val p = app.store.person(id) ?: return
        when {
            app.brain.modelFor(p) == null -> tell("${p.name} needs an AI model first. You can pick one in Settings.")
            app.brain.busy -> tell("The AI is busy. Try again in a moment.")
            app.store.unlearned(p).any { it.fromMe } -> app.brain.learn(listOf(id))
        }
    }

    private fun update() {
        form.refresh()
        val notes = app.store.notes(id)
        if (notes == shown) return
        shown = notes
        cards.removeAllViews()
        if (notes.isEmpty()) { cards.addView(label("Nothing yet. Notes show up after you've chatted for a while, or when you text something like \"remember that I work Saturdays\".", 15, look.soft), lp(FILL, WRAP, top = dp(20))); return }
        fun group(title: String, of: List<Note>) {
            if (of.isEmpty()) return
            cards.addView(label(title, 19, look.text, true), lp(FILL, WRAP, top = dp(22), bottom = dp(8)))
            of.sortedByDescending { it.time }.forEach { cards.addView(card(it), lp(FILL, WRAP, bottom = dp(8))) }
        }
        group("Pinned", notes.filter { it.pinned })
        Kind.entries.forEach { k -> group(k.label, notes.filter { it.kind == k && !it.pinned }) }
    }

    private fun card(n: Note): View = row(this).apply {
        background = press(round(look.theirs, 16), look); setPadding(dp(16), dp(12), dp(6), dp(12))
        addView(column(context).apply {
            addView(label(nice(short(n.text)), 16, look.text))
            addView(label((if (n.fresh) "New · " else "") + Notebook.ago(n.time, System.currentTimeMillis(), java.time.ZoneId.systemDefault()).replaceFirstChar { it.uppercase() }, 12.5f, if (n.fresh) look.accent else look.soft))
        }, lp(0, WRAP, 1f))
        addView(label(if (n.pinned) "Unpin" else "Pin", 14, look.accent, true).apply {
            gravity = Gravity.CENTER; minWidth = dp(56); minHeight = dp(48); contentDescription = "${if (n.pinned) "Unpin" else "Pin"}: ${n.text}"
            setOnClickListener { app.store.change(n.copy(pinned = !n.pinned)); app.changed() }
        })
        contentDescription = nice(short(n.text))
        setOnClickListener { edit(n) }
    }

    private fun edit(n: Note?) {
        var kind = n?.kind ?: Kind.FACT
        val box = EditText(this).apply {
            setText(n?.text ?: ""); hint = "For example: works Saturdays"; contentDescription = "Note"; setSelection(text.length)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE; filters = arrayOf(android.text.InputFilter.LengthFilter(Notebook.LONGEST))
        }
        val holder = column(this).apply { setPadding(dp(20), dp(12), dp(20), 0); addView(box, lp(FILL, WRAP, bottom = dp(12))) }
        val choice = Form(this, look, holder)
        choice.choice(Kind.entries.map { it.label }, { kind.ordinal }) { kind = Kind.entries[it] }; choice.refresh()
        val d = AlertDialog.Builder(this).setTitle(if (n == null) "New note" else "Fix this note").setView(holder).setNegativeButton("Cancel", null).setPositiveButton("Save") { _, _ ->
            val t = Prompt.clean(box.text.toString()).replace('\n', ' ').trim()
            if (t.isNotEmpty()) { if (n == null) app.store.remember(id, kind, t, false) else app.store.change(n.copy(kind = kind, text = t)); app.changed() }
        }
        if (n != null) d.setNeutralButton("Delete") { _, _ -> app.store.forget(n.id); app.changed() }
        d.show()
    }

    companion object {
        fun intent(c: Context, person: Long): Intent = Intent(c, NotebookActivity::class.java).putExtra("person", person)
        /** The model gets the longer wording. On screen the start only repeats itself. */
        fun short(t: String) = t.removePrefix("said to remember: ")
        fun nice(t: String) = t.replaceFirstChar { it.uppercase() }
    }
}
