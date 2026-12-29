package io.github.wookieboycot.characterchat

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.widget.EditText
import android.widget.LinearLayout

/** What one character may notice, or with no character, where the weather comes from and how long things are kept. */
class AwareActivity : Activity() {
    private var id = 0L
    private lateinit var look: Look
    private lateinit var body: LinearLayout
    private var form: Form? = null
    private val refresh = { form?.refresh(); Unit }

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        id = intent.getLongExtra("person", 0)
        val p = if (id == 0L) null else app.store.person(id) ?: return finish()
        look = Look(this, p?.color ?: 0)
        body = page(if (p == null) "Weather and phone info" else "What ${p.name} notices", look)
    }
    override fun onStart() { super.onStart(); if (isFinishing) return; app.listen(refresh); build() }
    override fun onStop() { super.onStop(); app.ignore(refresh) }

    private fun build() { body.removeAllViews(); form = Form(this, look, body).also { if (id == 0L) everyone(it) else one(it); it.refresh() } }

    private fun change(how: Aware.() -> Aware) { val p = app.store.person(id) ?: return; app.store.save(p.copy(aware = p.aware.how())); app.changed() }

    // ---- one character ----

    private fun one(f: Form) {
        val p = app.store.person(id) ?: return
        fun a() = app.store.person(id)?.aware ?: Aware()
        f.note { "Everything here is off until you turn it on. What ${p.name} notices stays on your phone, and they can only talk about it." }
        f.switch("Weather", "", { a().weather }) { on -> change { copy(weather = on) }; if (on && app.weather.words() == null) startActivity(intent(this, 0)) }
        f.note { if (!a().weather) "" else app.weather.words()?.let { "Now: $it" } ?: "There's no weather yet. Set it up under Weather and phone info in Settings." }
        f.switch("Holidays and birthdays", "", { a().days }) { change { copy(days = it) } }
        f.link("${p.name}'s birthday", { birthday(app.store.person(id)?.birthday ?: "") }) { pickDay(app.store.person(id)?.birthday ?: "") { d -> app.store.person(id)?.let { app.store.save(it.copy(birthday = d)) } } }
        f.switch("Battery", "How full it is, and if it's charging", { a().battery }) { change { copy(battery = it) } }
        f.switch("Calendar", "Your events for today and tomorrow", { a().calendar }) { on -> change { copy(calendar = on) }; if (on) need(Manifest.permission.READ_CALENDAR, 1) }
        f.switch("Steps", "How far you've walked today", { a().steps }) { on -> change { copy(steps = on) }; if (on) need(Manifest.permission.ACTIVITY_RECOGNITION, 2) }
        f.switch("Music", "The song that's playing. Needs notification access", { a().music }) { on -> change { copy(music = on) }; if (on && !Phone.canRead(this)) access() }

        f.title("Notifications from apps", "Only from apps you pick. Others are never read or saved, and texts with sign-in codes are always skipped.")
        if ((a().apps.isNotEmpty() || a().music) && !Phone.canRead(this)) f.link("Turn on notification access", { "${p.name} can't see any of this without it" }) { access() }
        for ((name, r) in a().apps.map { (k, r) -> (k to Phone.label(this, k)) to r }.sortedBy { it.first.second.lowercase() })
            f.link(name.second, { r.much.label + if (r.now) ". ${p.name} texts you about it" else "" }) { rule(name.first, name.second, r) }
        f.link("Add an app") { add() }
        if (a().apps.values.any { it.now } && app.brain.timing(p).first == 0) f.link("${p.name} may not text first yet", { "Tap to allow it, or they'll only mention these when you text" }) { startActivity(TimingActivity.intent(this, id)) }
        val waiting = app.store.notices(id)
        if (waiting.isNotEmpty()) f.link("Forget what's waiting", { waiting.count { it.told == 0L }.let { if (it == 1) "1 notification" else "$it notifications" } + ". Chats and memories stay" }) { app.store.setNotices(id, emptyList()); build() }
    }

    private fun need(permission: String, code: Int) { if (!Phone.has(this, permission)) requestPermissions(arrayOf(permission), code) }
    override fun onRequestPermissionsResult(code: Int, names: Array<out String>, results: IntArray) {
        if (results.firstOrNull() == PackageManager.PERMISSION_GRANTED) return
        change { if (code == 1) copy(calendar = false) else copy(steps = false) }; refresh()
        tell("Your phone didn't allow it, so it stays off. You can change that in the phone's settings for this app, under Permissions.")
    }

    private fun access() {
        AlertDialog.Builder(this).setTitle("Notification access").setMessage("Android can only allow this for all notifications at once. This app keeps the ones from apps you pick and drops the rest right away.\n\nIf the switch is gray, open this app's phone settings, tap the three dots at the top, choose Allow restricted settings, then come back.")
            .setNeutralButton("Phone settings") { _, _ -> startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$packageName"))) }
            .setNegativeButton("Not now", null).setPositiveButton("Turn on") { _, _ ->
                runCatching { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, Phone.listener(this).flattenToString())) }
                    .onFailure { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
            }.show()
    }

    private fun pickApp(all: List<Pair<String, String>>, done: (Pair<String, String>) -> Unit) = AlertDialog.Builder(this).setTitle("Pick an app").setItems(all.map { it.second }.toTypedArray()) { _, i -> done(all[i]) }.show()

    private fun add() {
        val have = app.store.person(id)?.aware?.apps?.keys ?: return
        pickApp(Phone.apps(this).filter { it.first !in have }) { (k, name) ->
            val go = { change { copy(apps = apps + (k to AppRule())) }; build(); if (!Phone.canRead(this)) access() else rule(k, name, AppRule()) }
            if (Around.needsCare(k, name)) ask("$name may show money, passwords or sign-in codes, so it's blocked unless you allow it. Its notifications stay on your phone, but this character could bring them up.", "Allow anyway", go) else go()
        }
    }

    private fun rule(k: String, name: String, now: AppRule) {
        var r = now
        val holder = column(this).apply { setPadding(dp(20), dp(8), dp(20), 0) }
        val f = Form(this, look, holder)
        f.note { "What they see" }
        f.choice(Much.entries.map { it.label }, { r.much.ordinal }) { r = r.copy(much = Much.entries[it]) }
        f.note { "When they bring it up" }
        f.choice(listOf("When you're texting", "Right away"), { if (r.now) 1 else 0 }) { r = r.copy(now = it == 1) }
        f.refresh()
        AlertDialog.Builder(this).setTitle(name).setView(android.widget.ScrollView(this).apply { addView(holder) })
            .setNeutralButton("Remove") { _, _ -> change { copy(apps = apps - k) }; app.store.setNotices(id, app.store.notices(id).filter { it.app != k }); build() }
            .setNegativeButton("Cancel", null).setPositiveButton("Save") { _, _ -> change { copy(apps = apps + (k to r)) }; build() }.show()
    }

    // ---- everyone ----

    private fun everyone(f: Form) {
        f.title("Weather", "For characters that may notice it.")
        f.choice(WeatherFrom.entries.map { it.label }, { app.prefs.weatherFrom.ordinal }) { i ->
            if (i != app.prefs.weatherFrom.ordinal) { app.prefs.weatherFrom = WeatherFrom.entries[i]; app.prefs.weather = ""; body.post { build() } }
        }
        when (app.prefs.weatherFrom) {
            WeatherFrom.TYPED -> f.link("The weather now", { app.weather.words() ?: "Tap to type it in" }) { words("The weather now", app.weather.words() ?: "", "For example: 40 degrees and raining") { app.weather.set(it) } }
            WeatherFrom.APP -> {
                f.link("Weather app", { app.prefs.weatherApp.let { if (it.isEmpty()) "Tap to pick it" else Phone.label(this, it) } }) { pickApp(Phone.apps(this)) { app.prefs.weatherApp = it.first; if (!Phone.canRead(this)) access(); refresh() } }
                f.note { app.weather.words()?.let { "Now: $it" } ?: "Nothing yet. It works only if that app puts the weather in a notification. Turn that on in the weather app." }
            }
            WeatherFrom.CITY -> {
                f.link("City", { app.prefs.city.ifEmpty { "Tap to type a city" } }) { words("City", app.prefs.city, "For example: Springfield") { c -> city(c) } }
                f.note { app.weather.words()?.let { "Now: $it" } ?: "" }
                f.note { "This is the only part that uses the internet. It sends the city you type and its place on the map to Open-Meteo, never your location. Offline in Settings turns it off. Weather data by Open-Meteo.com." }
            }
        }
        f.title("Your birthday")
        f.link("Birthday", { birthday(app.prefs.birthday) }) { pickDay(app.prefs.birthday) { app.prefs.birthday = it } }
        f.title("Waiting list", "Notifications wait here until a character writes. Repeated ones are combined, and newer updates replace older ones.")
        f.link("Forget notifications after", { Plan.span(app.prefs.forgetNotices) }) { span("Forget after (1 day at most)", app.prefs.forgetNotices, 5) { app.prefs.forgetNotices = it; refresh() } }
        f.link("Forget the weather after", { Plan.span(app.prefs.forgetWeather) }) { span("Forget after", app.prefs.forgetWeather, 10) { app.prefs.forgetWeather = it; refresh() } }
        f.link("Most that can wait for each character", { "${app.prefs.queueMost}. The least important go first when it's full" }) { number("How many (1 to 30)", app.prefs.queueMost, 1..30) { app.prefs.queueMost = it; refresh() } }
        f.link("Go back to the starting settings") { app.prefs.forgetNotices = 360; app.prefs.forgetWeather = 180; app.prefs.queueMost = 10; refresh() }
    }

    private fun city(name: String) = app.weather.find(name) { all, e ->
        if (isDestroyed) return@find
        if (e != null) return@find tell(e)
        fun use(i: Int) = app.weather.use(all[i]) { p -> if (!isDestroyed) { if (p != null) tell(p); refresh() } }
        if (all.size == 1) use(0) else AlertDialog.Builder(this).setTitle("Which one?").setItems(all.map { it.first }.toTypedArray()) { _, i -> use(i) }.show()
    }

    private fun words(title: String, now: String, hint: String, set: (String) -> Unit) {
        val box = EditText(this).apply { setText(now); this.hint = hint; contentDescription = title; setSingleLine(); setSelection(text.length) }
        val holder = LinearLayout(this).apply { setPadding(dp(20), dp(12), dp(20), 0); addView(box, lp(FILL, WRAP)) }
        AlertDialog.Builder(this).setTitle(title).setView(holder).setNegativeButton("Cancel", null).setPositiveButton("Save") { _, _ -> box.text.toString().trim().takeIf { it.isNotEmpty() }?.let(set); refresh() }.show()
    }

    private fun birthday(d: String) = d.split('-').mapNotNull { it.toIntOrNull() }.takeIf { it.size == 2 }?.let { (m, x) -> "${java.time.Month.of(m).getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.US)} $x" } ?: "Not set"
    private fun pickDay(now: String, set: (String) -> Unit) {
        val (m, d) = now.split('-').mapNotNull { it.toIntOrNull() }.takeIf { it.size == 2 } ?: listOf(1, 1)
        // The year doesn't matter, but this one has a February 29.
        android.app.DatePickerDialog(this, { _, _, a, b -> set("${a + 1}-$b"); refresh() }, 2024, m - 1, d).apply {
            setTitle("Month and day"); setButton(android.content.DialogInterface.BUTTON_NEUTRAL, "Remove") { _, _ -> set(""); refresh() }
        }.show()
    }

    companion object { fun intent(c: Context, person: Long): Intent = Intent(c, AwareActivity::class.java).putExtra("person", person) }
}
