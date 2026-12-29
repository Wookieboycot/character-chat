package io.github.wookieboycot.characterchat

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout

/** Everything about one character. It saves by itself when you leave. */
class PersonActivity : Activity() {
    private lateinit var p: Person
    private lateinit var form: Form
    private lateinit var picture: LinearLayout
    private lateinit var name: EditText; private lateinit var about: EditText; private lateinit var story: EditText; private lateinit var style: EditText; private lateinit var opening: EditText

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        p = app.store.person(intent.getLongExtra("person", 0)) ?: return finish()
        val look = Look(this, p.color)
        val body = page("Character", look)
        form = Form(this, look, body)
        picture = LinearLayout(this).apply { gravity = Gravity.CENTER; contentDescription = "Change the picture"; setOnClickListener { pick() } }
        body.addView(picture, lp(FILL, WRAP, top = dp(8)))
        body.addView(button("Change the picture", look) { pick() }, lp(FILL, WRAP, top = dp(12)))
        name = form.field("Name", p.name)

        form.title("How they act")
        form.note { Plan.summary(p.name, app.brain.timing(p), app.brain.quiet(p), p.knowsTime) }
        form.link("When and how much they reply", { if (p.timing == null && p.saverTiming == null && p.quiet == null) "Same as everyone" else "Their own settings" }) { startActivity(TimingActivity.intent(this, p.id)) }
        form.link("What they remember", { app.store.notes(p.id).size.let { if (it == 0) "Nothing yet" else if (it == 1) "1 note" else "$it notes" } }) { startActivity(NotebookActivity.intent(this, p.id)) }
        form.link("What they notice", { p.aware.run { listOfNotNull("weather".takeIf { weather }, "special days".takeIf { days }, "battery".takeIf { battery }, "calendar".takeIf { calendar }, "steps".takeIf { steps }, "music".takeIf { music }, apps.size.takeIf { it > 0 }?.let { if (it == 1) "1 app" else "$it apps" }) }
            .let { if (it.isEmpty()) "Nothing" else it.joinToString(", ").replaceFirstChar { c -> c.uppercase() } } }) { startActivity(AwareActivity.intent(this, p.id)) }
        form.link("Colors, texts and background") { startActivity(LookActivity.intent(this, p.id)) }
        form.switch("Knows the time and day", "Can say good morning, or ask why you're up so late", { p.knowsTime }) { change { copy(knowsTime = it) } }
        form.switch("Can write longer texts", "", { p.long }) { change { copy(long = it) } }
        form.slider("Creativity", 2, { listOf("steady", "balanced", "wild")[it] }, { p.creative }) { n -> change { copy(creative = n) } }
        form.link("AI model", { Models.byId(p.model)?.name ?: "Same as everyone" }) {
            val names = listOf("Same as everyone") + Models.all.map { it.name }
            android.app.AlertDialog.Builder(this).setSingleChoiceItems(names.toTypedArray(), Models.all.indexOfFirst { it.id == p.model } + 1) { d, i ->
                d.dismiss(); change { copy(model = if (i == 0) "" else Models.all[i - 1].id) }; form.refresh()
                if (i > 0 && !app.downloads.ready(Models.all[i - 1])) tell("${Models.all[i - 1].name} isn't on your phone yet. Until you download it in Settings, ${p.name} uses the other one.")
            }.show()
        }

        form.title("Voice", "Read by your phone's own voice app, only with voices that work offline.")
        form.link("Voice", { if (p.voice.isEmpty()) "Your phone's normal voice" else "Their own" }) { app.voice.choices { all ->
            if (isDestroyed) return@choices
            if (all.isEmpty()) return@choices tell(ChatActivity.NO_VOICE)
            fun hear() = app.voice.say(p, "Hey, it's ${p.name}. How does this sound?")
            android.app.AlertDialog.Builder(this).setTitle("Tap to hear one").setSingleChoiceItems((listOf("Your phone's normal voice") + all.map { it.second }).toTypedArray(), all.indexOfFirst { it.first == p.voice } + 1) { _, i ->
                change { copy(voice = if (i == 0) "" else all[i - 1].first) }; form.refresh(); hear()
            }.setPositiveButton("Done", null).show()
        } }
        form.slider("Pitch", 10, { if (it < 4) "low" else if (it > 6) "high" else "normal" }, { p.pitch }) { n -> change { copy(pitch = n) } }
        form.slider("Speed", 10, { if (it < 4) "slow" else if (it > 6) "fast" else "normal" }, { p.speed }) { n -> change { copy(speed = n) } }
        form.link("Hear it") { app.voice.say(p, "Hey, it's ${p.name}. How does this sound?") { if (!isDestroyed) tell(ChatActivity.NO_VOICE) } }
        form.switch("Read new texts aloud", "Only while their chat is open", { p.reads }) { change { copy(reads = it) } }

        form.title("Who they are")
        about = form.field("Personality", p.about, 6)
        style = form.field("How they talk", p.style, 3, "For example: lots of slang, no capitals")
        story = form.field("Backstory", p.story, 3)
        opening = form.field("First text in a new chat", p.opening)
        body.addView(button("Start the chat over", look) { ask("This deletes every text in this chat, but not what they remember. It can't be undone.", "Delete chat") { keep(); app.brain.stop(); app.store.clearChat(p); app.changed(); finish() } }, lp(FILL, WRAP, top = dp(28)))
    }

    override fun onStart() { super.onStart(); if (isFinishing) return; app.store.person(p.id)?.let { p = it }; face(); form.refresh() }
    override fun onPause() { super.onPause(); if (::opening.isInitialized && app.store.person(p.id) != null) keep() }

    private fun face() { picture.removeAllViews(); picture.addView(face(p, 96), lp(dp(96), dp(96))) }

    /** Saves one change on top of what is stored now, so other screens can change the same character. */
    private fun change(how: Person.() -> Person) { p = (app.store.person(p.id) ?: return).how(); app.store.save(p); app.changed() }
    private fun keep() {
        fun of(e: EditText, most: Int) = e.text.toString().trim().take(most)
        val n = of(name, 40); val a = of(about, 6000); val t = of(style, 2000); val b = of(story, 3000); val o = of(opening, 1000)
        change { copy(name = n.ifEmpty { this.name }, about = a, style = t, story = b, opening = o) }
    }

    private fun pick() = startActivityForResult(Intent(MediaStore.ACTION_PICK_IMAGES).setType("image/*"), 1)

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        super.onActivityResult(code, result, data)
        app.pictures.add(data?.data ?: return, 512) { n -> if (n == null) tell("That picture couldn't be opened.") else { change { copy(face = n) }; face() } }
    }

    companion object { fun intent(c: Context, person: Long): Intent = Intent(c, PersonActivity::class.java).putExtra("person", person) }
}

/** Makes a new character from a few questions. */
class SetupActivity : Activity() {
    private val scales = listOf(
        Triple("Shy", "Bold", listOf("very shy", "a bit shy", "", "confident", "very bold")),
        Triple("Serious", "Silly", listOf("very serious", "rather serious", "", "playful", "very silly")),
        Triple("Blunt", "Gentle", listOf("very blunt", "direct", "", "kind", "very gentle")),
        Triple("Calm", "Dramatic", listOf("very calm", "easygoing", "", "expressive", "very dramatic")),
    )
    private val set = intArrayOf(2, 2, 2, 2)
    private val styles = listOf("Normal texting" to "", "All lowercase" to "Texts in all lowercase with little punctuation.", "Lots of slang" to "Uses a lot of slang and abbreviations.", "Proper grammar" to "Always uses full sentences and proper grammar.", "Lots of emoji" to "Puts emoji in most texts.")
    private var how = 0

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        saved?.getIntArray("set")?.copyInto(set); how = saved?.getInt("how") ?: 0
        val color = Colors.basic[app.store.people().size % Colors.basic.size]
        val look = Look(this, color)
        val body = page("New character", look)
        val form = Form(this, look, body)
        val name = form.field("What's their name?", "")
        val who = form.field("Who are they?", "", 3, "For example: a retired pirate who runs a bakery")
        form.title("What are they like?")
        scales.forEachIndexed { i, (a, b, words) -> form.slider("$a to ${b.lowercase()}", 4, { words[it].ifEmpty { "in between" } }, { set[i] }) { set[i] = it } }
        form.title("How do they text?")
        form.choice(styles.map { it.first }, { how }) { how = it }
        val loves = form.field("What do they love or hate?", "", 2)

        fun made(): Person? {
            val n = name.text.toString().trim()
            if (n.isEmpty()) { name.error = "They need a name"; name.requestFocus(); return null }
            val traits = scales.mapIndexedNotNull { i, s -> s.third[set[i]].takeIf { it.isNotEmpty() } }
            val about = listOf(
                who.text.toString().trim().let { if (it.isEmpty()) "" else "$n is ${it.trimEnd('.')}." }, if (traits.isEmpty()) "" else "$n is ${traits.joinToString(", ")}.",
                loves.text.toString().trim().let { if (it.isEmpty()) "" else "Loves and hates: $it" },
            ).filter { it.isNotEmpty() }.joinToString(" ")
            return Person(name = n.take(40), about = about, style = styles[how].second, color = color, opening = "")
        }

        form.title("Hear how they sound")
        val sample = label("", 16.5f, look.text).apply { setPadding(dp(15), dp(10), dp(15), dp(11)); visibility = android.view.View.GONE }
        body.addView(sample, lp(WRAP, WRAP, bottom = dp(10)))
        lateinit var hear: android.widget.TextView
        hear = button("Try a text", look) {
            val p = made() ?: return@button
            if (app.brain.model == null) return@button tell("You need an AI model first. You can pick one in Settings.")
            hear.isEnabled = false; hear.text = "${p.name} is typing…"
            app.brain.sample(p) { t ->
                if (isDestroyed) return@sample
                hear.isEnabled = true; hear.text = if (t == null) "That didn't work. Try again" else "Try another"
                if (t != null) { sample.background = bubble(p, false, true, true, look); sample.text = t; sample.visibility = android.view.View.VISIBLE }
            }
        }
        body.addView(hear, lp(FILL, WRAP))
        body.addView(button("Create", look, true) {
            val p = made() ?: return@button
            val id = app.store.create(p); app.changed()
            startActivity(ChatActivity.intent(this, id)); finish()
        }, lp(FILL, WRAP, top = dp(28)))
        form.refresh()
    }

    override fun onSaveInstanceState(b: Bundle) { super.onSaveInstanceState(b); b.putIntArray("set", set); b.putInt("how", how) }
}
