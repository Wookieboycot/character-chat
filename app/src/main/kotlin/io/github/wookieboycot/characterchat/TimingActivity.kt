package io.github.wookieboycot.characterchat

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.LinearLayout

/** When and how much characters reply: for everyone, or for one of them. */
class TimingActivity : Activity() {
    private var id = 0L
    private var saver = false
    private var advanced = false
    private lateinit var look: Look
    private lateinit var body: LinearLayout

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        id = intent.getLongExtra("person", 0)
        saver = saved?.getBoolean("saver") ?: false; advanced = saved?.getBoolean("advanced") ?: false
        val p = person()
        if (id != 0L && p == null) return finish()
        look = Look(this, p?.color ?: 0)
        body = page(if (p == null) "Replies" else "${p.name}'s replies", look)
        build()
    }
    override fun onSaveInstanceState(b: Bundle) { super.onSaveInstanceState(b); b.putBoolean("saver", saver); b.putBoolean("advanced", advanced) }

    private fun person() = if (id == 0L) null else app.store.person(id)
    private val own get() = person()?.let { it.timing != null || it.saverTiming != null || it.quiet != null } ?: true
    private val timing get() = person().let { p -> if (saver) p?.saverTiming ?: app.prefs.saverTiming else p?.timing ?: app.prefs.timing }
    private val quiet get() = person()?.quiet ?: app.prefs.quiet

    private fun save(t: Timing) {
        val p = person()
        when { p == null -> if (saver) app.prefs.saverTiming = t else app.prefs.timing = t; saver -> app.store.save(p.copy(saverTiming = t)); else -> app.store.save(p.copy(timing = t)) }
        done()
    }
    private fun save(q: Quiet) { val p = person(); if (p == null) app.prefs.quiet = q else app.store.save(p.copy(quiet = q)); done() }
    private fun done() { app.brain.settle(); app.changed(); build() }

    private fun build() {
        body.removeAllViews()
        val f = Form(this, look, body)
        val p = person()
        if (p != null) {
            f.switch("Same as everyone", "Turn this off to give ${p.name} their own settings", { !own }) { same ->
                app.store.save(if (same) p.copy(timing = null, saverTiming = null, quiet = null) else p.copy(timing = app.prefs.timing, saverTiming = app.prefs.saverTiming, quiet = app.prefs.quiet)); done()
            }
            f.note { Plan.summary(p.name, app.brain.timing(p), quiet, p.knowsTime) }
        }
        if (own) {
            f.choice(listOf("Normal", "Power saver"), { if (saver) 1 else 0 }) { saver = it == 1; build() }
            f.title("Quick setup")
            f.choice(Timing.presets.map { it.first }, { Timing.presets.indexOfFirst { it.second == timing.withFirst(Timing()) } }) { save(Timing.presets[it].second.withFirst(timing)) }

            f.title("When they reply")
            f.choice(When.entries.map { it.label }, { timing.how.ordinal }) { save(timing.copy(how = When.entries[it])) }
            when (timing.how) {
                When.DELAY -> {
                    f.link("At least", { Plan.span(timing.delayFrom) }) { span("Wait at least", timing.delayFrom, 0) { save(timing.copy(delayFrom = it, delayTo = maxOf(it, timing.delayTo))) } }
                    f.link("At most", { Plan.span(timing.delayTo) }) { span("Wait at most", timing.delayTo, 1) { save(timing.copy(delayTo = it, delayFrom = minOf(it, timing.delayFrom))) } }
                }
                When.SCHEDULE -> {
                    if (timing.clock.isEmpty()) f.link("Every", { Plan.span(timing.every) }) { span("Check texts every", timing.every, 5) { save(timing.copy(every = it)) } }
                    for (c in timing.clock) f.link(Plan.time(c), { "Tap to remove" }) { save(timing.copy(clock = timing.clock - c)) }
                    f.link(if (timing.clock.isEmpty()) "Use set times instead" else "Add a time") { clock(9 * 60, "Reply at") { save(timing.copy(clock = (timing.clock + it).distinct().sorted())) } }
                }
                else -> Unit
            }

            f.title("How many texts in a reply")
            val counts = listOf(1, Timing.FEW, Timing.DECIDES)
            f.choice(listOf("One", "A few", "They decide"), { counts.indexOf(timing.most) }) { save(timing.copy(most = counts[it])) }

            f.title("Texting first", "How often they may start a conversation in one day. After two texts without an answer, they wait for you.")
            val times = listOf(0, 1, 2, 4)
            f.choice(listOf("Never", "Once", "Twice", "Up to 4 times") + if (timing.first in times) "Other" else "Up to ${timing.first} times", { times.indexOf(timing.first).let { if (it < 0) 4 else it } }) {
                if (it < 4) save(timing.copy(first = times[it])) else number("Times a day (0 to 12)", timing.first, 0..12) { n -> save(timing.copy(first = n)) }
            }
            if (timing.first > 0) {
                f.link("Between", { "${Plan.time(timing.firstFrom)} and ${Plan.time(timing.firstTo)}" }) { clock(timing.firstFrom, "Not before") { a -> clock(timing.firstTo, "Not after") { b -> if (a != b) save(timing.copy(firstFrom = a, firstTo = b)) } } }
                f.link("After the last text, wait", { "At least ${Plan.span(timing.rest)}" }) { span("Wait at least", timing.rest, 0) { save(timing.copy(rest = it)) } }
                if (timing.how == When.OPEN) f.note { "They only reply when you open the app, so they only text first then too." }
            }

            f.title("Quiet hours", "They won't text you during these, unless you have the app open.")
            if (!quiet.any) f.link("Add quiet hours") { clock(22 * 60, "Quiet from") { a -> clock(7 * 60, "Quiet until") { b -> if (a != b) save(Quiet(List(7) { a to b })) } } }
            else {
                quiet.days.forEachIndexed { i, q ->
                    val day = java.time.DayOfWeek.of(i + 1).getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.US)
                    fun put(v: Pair<Int, Int>?) = save(Quiet(quiet.days.toMutableList().also { it[i] = v }))
                    f.link(day, { q?.let { "${Plan.time(it.first)} to ${Plan.time(it.second)}" } ?: "Not quiet" }) {
                        if (q == null) clock(22 * 60, "$day: quiet from") { a -> clock(7 * 60, "Quiet until") { b -> if (a != b) put(a to b) } }
                        else android.app.AlertDialog.Builder(this).setTitle(day).setItems(arrayOf("Change the times", "Not quiet on this day")) { _, w ->
                            if (w == 1) put(null) else clock(q.first, "$day: quiet from") { a -> clock(q.second, "Quiet until") { b -> if (a != b) put(a to b) } }
                        }.show()
                    }
                }
                f.link("Remove all quiet hours") { save(Quiet()) }
            }

            f.title("Advanced")
            if (!advanced) f.link("Show more settings") { advanced = true; build() }
            else {
                f.link("Wait for more texts", { "${timing.combine} seconds after your last one, so texts in a row get one reply" }) { number("Seconds (0 to 86400)", timing.combine, 0..86400) { save(timing.copy(combine = it)) } }
                f.link("Texts are far apart after", { Plan.span(timing.gap) }) { span("Far apart after", timing.gap, 1) { save(timing.copy(gap = it)) } }
                f.link("When your texts are far apart", { timing.gaps.label }) {
                    android.app.AlertDialog.Builder(this).setSingleChoiceItems(Gaps.entries.map { it.label }.toTypedArray(), timing.gaps.ordinal) { d, i -> d.dismiss(); save(timing.copy(gaps = Gaps.entries[i])) }.show()
                }
            }
            if (p == null) {
                f.title("Power saver")
                f.link("Also use it below", { if (app.prefs.saverBelow == 0) "Off. It starts with your phone's power saver" else "${app.prefs.saverBelow}% battery" }) { number("Battery level (0 turns it off)", app.prefs.saverBelow, 0..99) { app.prefs.saverBelow = it; done() } }
                val color = android.os.Build.MANUFACTURER.lowercase() in listOf("oneplus", "oppo", "realme")
                f.title("Late replies", if (color) "Your phone holds back apps that are closed. On the next page, tap Battery usage, then turn on Allow background activity and Allow auto launch."
                    else "Android can hold back replies while the app is closed. On the next page, let the app use the battery without limits.")
                f.link("Open this app's phone settings") { startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$packageName"))) }
            }
            f.link("Go back to the starting settings") { ask("This puts back the timing for both Normal and Power saver, and removes quiet hours.", "Reset") {
                if (p == null) { app.prefs.timing = Timing(); app.prefs.saverTiming = Timing.saver; app.prefs.quiet = Quiet() } else app.store.save(p.copy(timing = Timing(), saverTiming = Timing.saver, quiet = Quiet()))
                done()
            } }
        }
        f.refresh()
    }

    companion object { fun intent(c: Context, person: Long): Intent = Intent(c, TimingActivity::class.java).putExtra("person", person) }
}
