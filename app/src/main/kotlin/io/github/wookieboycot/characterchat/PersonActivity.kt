package io.github.wookieboycot.characterchat

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.text.InputType
import android.widget.EditText

/** The character's name and personality. */
class PersonActivity : Activity() {
    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        val look = Look(this)
        val p = app.store.person(1)
        val body = page("Character", look)
        fun field(title: String, value: String, lines: Int, key: Int): EditText {
            body.addView(label(title, 14, look.soft, true), lp(FILL, WRAP, top = dp(18), bottom = dp(6)))
            return EditText(this).apply {
                id = key; setText(value); textSize = 16f; setTextColor(look.text); background = round(look.theirs, 16); setPadding(dp(16), dp(12), dp(16), dp(12))
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or (if (lines > 1) InputType.TYPE_TEXT_FLAG_MULTI_LINE else 0)
                if (lines > 1) { minLines = lines; gravity = android.view.Gravity.TOP }
                body.addView(this, lp(FILL, WRAP))
            }
        }
        val name = field("Name", p.name, 1, 101)
        val about = field("Personality, backstory and how they talk", p.about, 7, 102)
        val opening = field("First text in a new chat", p.opening, 1, 103)
        fun keep(): Person? {
            val n = name.text.toString().trim()
            if (n.isEmpty()) { name.error = "They need a name"; return null }
            return p.copy(name = n.take(40), about = about.text.toString().trim().take(4000), opening = opening.text.toString().trim().take(500)).also { app.store.savePerson(it); app.changed() }
        }
        body.addView(button("Save", look, true) { if (keep() != null) finish() }, lp(FILL, WRAP, top = dp(24)))
        body.addView(button("Start the chat over", look) {
            AlertDialog.Builder(this).setMessage("This deletes every text in this chat. It can't be undone.").setNegativeButton("Cancel", null)
                .setPositiveButton("Delete chat") { _, _ -> app.brain.stop(); keep()?.let { app.store.clearChat(it); app.changed(); finish() } }.show()
        }, lp(FILL, WRAP, top = dp(12)))
    }
}
