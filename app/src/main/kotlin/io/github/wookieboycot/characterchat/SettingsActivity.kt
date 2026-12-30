package io.github.wookieboycot.characterchat

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.ConnectivityManager
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout

class SettingsActivity : Activity() {
    private lateinit var look: Look
    private lateinit var body: LinearLayout
    private lateinit var form: Form
    private val refresh = { form.refresh() }

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        look = Look(this)
        body = page("Settings", look)
        form = Form(this, look, body)

        form.title("Replies", "Every character does this, unless it has its own settings.")
        form.link("When and how much they reply", { Plan.words(app.prefs.timing).replaceFirstChar { it.uppercase() } + ". In power saver: " + Plan.words(app.prefs.saverTiming) }) { startActivity(TimingActivity.intent(this, 0)) }

        form.link("Weather and phone info", { "For characters that may notice things around you" }) { startActivity(AwareActivity.intent(this, 0)) }

        form.title("AI model", "Both can stay on your phone. Only one is loaded at a time.")
        Models.all.forEach(::model)

        form.title("Memory use", "In power saver, the model always unloads after each reply.")
        form.link("Unload the model", { when (app.prefs.unload) {
            Unload.AFTER_REPLY -> "After each reply"
            Unload.AFTER_LEAVING -> "${Plan.span(app.prefs.unloadMinutes).replaceFirstChar { it.uppercase() }} after you leave the app"
            Unload.WHILE_OPEN -> "When you leave the app"
        } }) { chooseUnload() }
        form.switch("Lighter model while the app is closed", "Uses Qwen3.5 4B for replies in the background, when it's on your phone. Android gives a closed app about half the memory, so Stheno 8B can be slow there", { app.prefs.lightWhenClosed }) { app.prefs.lightWhenClosed = it }
        form.link("Test speed, RAM and heat") { startActivity(Intent(this, SpeedActivity::class.java)) }

        form.title("Heat and games", "Replies in the background wait and carry on later. With the app open, characters always reply.")
        form.switch("Wait sooner when the phone gets warm", "Off, they only wait when it's hot", { app.prefs.coolOnly }) { app.prefs.coolOnly = it }
        form.link("Wait while I play", { app.prefs.games.size.let { if (it == 0) "No games picked" else if (it == 1) "1 game" else "$it games" } + if (app.prefs.games.isNotEmpty() && !Phone.canSeeOpenApp(this)) ". Needs usage access, tap to turn it on" else "" }) { games() }

        form.title("Dark mode")
        form.choice(listOf("Same as my phone", "On", "Off"), { app.prefs.dark }) { if (it != app.prefs.dark) { app.prefs.dark = it; app.prefs.applyDark(this) } }
        form.switch("Black background", "In dark mode. Saves a little battery on your kind of screen", { app.prefs.black }) { app.prefs.black = it; if (look.dark) recreate() }

        form.title("App lock", "Uses your fingerprint, face or screen lock. Notifications then hide what a text says.")
        form.switch("Lock this app", "", { app.prefs.lock }) { on ->
            if (on && !app.lock.possible()) tell("Your phone has no screen lock yet. Set one up in the phone's settings first.") else { if (on) app.lock.unlock(); app.prefs.lock = on; setRecentsScreenshotEnabled(!on) }
        }
        form.link("Lock again", { if (app.prefs.lockAfter == 0) "As soon as you leave the app" else "${Plan.span(app.prefs.lockAfter).replaceFirstChar { it.uppercase() }} after you leave the app" }) { number("Minutes after leaving (0 to 240)", app.prefs.lockAfter, 0..240) { app.prefs.lockAfter = it; refresh() } }

        form.title("Internet", "Chats never leave your phone. The app only connects for models, updates and, if you turn it on, the weather for a city.")
        form.switch("Offline", "Blocks every connection this app can make", { app.prefs.offline }) { app.prefs.offline = it; app.changed() }
        form.link("See every connection") { startActivity(Intent(this, LogActivity::class.java)) }

        form.title("Updates", "This is version ${app.updater.current.versionName}. Installing a newer one replaces it, and your chats, memories and models stay.")
        form.link("Open the download page", { "In your browser. Pick the newest build, then test-app" }) { runCatching { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(Updater.BUILDS))) }.onFailure { tell("No browser could open the page.") } }
        form.switch("Look for finished releases", "Once a day at most, when you open the app", { app.prefs.autoUpdate }) { app.prefs.autoUpdate = it }
        updateRow()

        form.link("Licenses", { "The AI engine, models and weather" }) { tell(assets.open("licenses.txt").use { String(it.readBytes()) }) }

        form.title("Backup", "One file with your chats, characters, pictures and settings, locked with a password. The AI models aren't in it.")
        form.link("Save a backup") { password(true) }
        form.link("Bring back a backup") { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 2) }
        refresh()
    }

    override fun onStart() { super.onStart(); app.listen(refresh); refresh() }
    override fun onStop() { super.onStop(); app.ignore(refresh) }

    private fun model(m: Model) {
        val status = label("", 13, look.soft)
        val main = button("", look, true) {}
        val delete = button("Delete", look) { confirmDelete(m) }
        body.addView(column(this).apply {
            background = round(look.theirs, 18); setPadding(dp(16), dp(14), dp(16), dp(14))
            addView(label(m.name, 17, look.text, true)); addView(label(m.note, 14, look.text)); addView(status, lp(FILL, WRAP, top = dp(4)))
            addView(row(context).apply { addView(main, lp(0, WRAP, 1f)); addView(delete, lp(WRAP, WRAP, left = dp(8))) }, lp(FILL, WRAP, top = dp(12)))
        }, lp(FILL, WRAP, bottom = dp(10)))
        form.onRefresh {
            val s = app.downloads.state(m)
            val using = app.brain.model == m
            val busy = app.downloads.active
            status.setTextColor(if (s is DownloadState.Failed) look.bad else look.soft)
            status.text = when (s) {
                is DownloadState.None -> if (app.downloads.partBytes(m) > 0) "Paused with %.1f of %.1f GB done".format(app.downloads.partBytes(m) / 1e9, m.gigabytes) else "%.1f GB download".format(m.gigabytes)
                is DownloadState.Running -> "%.2f of %.2f GB".format(s.done / 1e9, s.total / 1e9)
                is DownloadState.Checking -> "Checking the file: ${(s.part * 100).toInt()}%"
                is DownloadState.Ready -> if (using) "In use" else "On your phone"
                is DownloadState.Failed -> s.why
            }
            val working = s is DownloadState.Running || s is DownloadState.Checking
            main.text = when { working -> "Pause"; s is DownloadState.Ready -> if (using) "In use" else "Use this one"; s is DownloadState.Failed || app.downloads.partBytes(m) > 0 -> "Carry on"; else -> "Download" }
            main.isEnabled = working || (s is DownloadState.Ready && !using) || (s !is DownloadState.Ready && busy == null)
            main.alpha = if (main.isEnabled) 1f else 0.5f
            main.setOnClickListener { if (working) app.downloads.cancel() else if (s is DownloadState.Ready) { app.prefs.model = m.id; if (!app.brain.busy) app.brain.unload(); app.changed() } else download(m) }
            delete.visibility = if (!working && (s is DownloadState.Ready || app.downloads.partBytes(m) > 0)) View.VISIBLE else View.GONE
        }
    }

    private fun download(m: Model) {
        if (app.prefs.offline) return tell("Offline is on, so nothing can be downloaded. Turn it off first.")
        val go = { startForegroundService(Intent(this, DownloadService::class.java).putExtra("model", m.id)); Unit }
        val cm = getSystemService(ConnectivityManager::class.java)
        if (!cm.isActiveNetworkMetered) go() else AlertDialog.Builder(this).setMessage("You aren't on Wi-Fi. This uses up to %.1f GB of mobile data.".format(m.gigabytes))
            .setNegativeButton("Wait for Wi-Fi", null).setPositiveButton("Download anyway") { _, _ -> go() }.show()
    }

    private fun confirmDelete(m: Model) {
        AlertDialog.Builder(this).setMessage("Delete ${m.name} from your phone? You'd have to download it again to use it. Your chats stay.")
            .setNegativeButton("Cancel", null).setPositiveButton("Delete") { _, _ -> if (app.brain.model == m) { app.brain.stop(); app.brain.unload() }; app.downloads.delete(m) }.show()
    }

    private fun chooseUnload() {
        val names = arrayOf("After each reply (least RAM)", "Some time after I leave the app", "Only when I leave the app")
        AlertDialog.Builder(this).setTitle("Unload the model").setSingleChoiceItems(names, app.prefs.unload.ordinal) { d, i ->
            d.dismiss(); app.prefs.unload = Unload.entries[i]; app.brain.settle(); refresh()
            if (i == Unload.AFTER_LEAVING.ordinal) number("Minutes after leaving (1 to 240)", app.prefs.unloadMinutes, 1..240) { app.prefs.unloadMinutes = it; app.brain.settle(); refresh() }
        }.setNegativeButton("Cancel", null).show()
    }

    private fun updateRow() {
        form.link("Updates", { when (val s = app.updater.state) {
            is UpdateState.Idle -> "Tap to check now"
            is UpdateState.Checking -> "Checking…"
            is UpdateState.Newest -> s.text
            is UpdateState.Found -> "Version ${s.update.name} is ready. Tap to see what's new"
            is UpdateState.Getting -> "Downloading: ${(s.part * 100).toInt()}%"
            is UpdateState.Failed -> s.why + ". Tap to try again"
        } }) {
            when (val s = app.updater.state) {
                is UpdateState.Found -> AlertDialog.Builder(this).setTitle("Version ${s.update.name}").setMessage((s.update.notes.joinToString("\n") { "• $it" }.ifEmpty { "No notes for this version." }) + "\n\nDownload size: %.1f MB".format(s.update.size / 1e6))
                    .setNegativeButton("Later", null).setPositiveButton("Install") { _, _ -> install(s.update) }.show()
                is UpdateState.Checking, is UpdateState.Getting -> Unit
                else -> app.updater.check()
            }
        }
    }

    private fun install(u: Update) {
        if (packageManager.canRequestPackageInstalls()) return app.updater.install(u)
        AlertDialog.Builder(this).setMessage("Android needs your permission first. On the next screen, allow Character Chat to install apps, then come back and tap Install again.")
            .setNegativeButton("Cancel", null).setPositiveButton("Open settings") { _, _ ->
                startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, android.net.Uri.parse("package:$packageName")))
            }.show()
    }

    private fun games() {
        if (app.prefs.games.isNotEmpty() && !Phone.canSeeOpenApp(this)) return usage()
        val all = Phone.apps(this); val on = BooleanArray(all.size) { all[it].first in app.prefs.games }
        AlertDialog.Builder(this).setTitle("Pick your games").setMultiChoiceItems(all.map { it.second }.toTypedArray(), on) { _, i, yes -> on[i] = yes }
            .setNegativeButton("Cancel", null).setPositiveButton("Save") { _, _ ->
                app.prefs.games = all.filterIndexed { i, _ -> on[i] }.map { it.first }.toSet(); refresh()
                if (app.prefs.games.isNotEmpty() && !Phone.canSeeOpenApp(this)) usage()
            }.show()
    }
    private fun usage() { AlertDialog.Builder(this).setMessage("To see that a game is open, this app needs Android's usage access. On the next page, pick Character Chat and turn it on. It only checks for the games you picked, and only when a reply is ready.\n\nIf the switch is gray, open this app's phone settings, tap the three dots, and choose Allow restricted settings.")
        .setNegativeButton("Not now", null).setPositiveButton("Open settings") { _, _ -> startActivity(Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS)) }.show() }

    // ---- backup ----

    private var secret: CharArray? = null
    private var chosen: android.net.Uri? = null

    private fun password(new: Boolean) {
        fun box(hint: String) = EditText(this).apply { this.hint = hint; contentDescription = hint; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD }
        val one = box("Password"); val two = box("Password again")
        val holder = column(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(one, lp(FILL, WRAP)); if (new) addView(two, lp(FILL, WRAP)) }
        AlertDialog.Builder(this).setTitle(if (new) "Choose a password" else "Backup password").setMessage(if (new) "Use at least 8 characters. Without it, nobody can open the backup, and that includes you." else null)
            .setView(holder).setNegativeButton("Cancel", null).setPositiveButton("Continue") { _, _ ->
                val p = one.text.toString()
                when {
                    new && p.length < 8 -> tell("The password needs at least 8 characters.")
                    new && p != two.text.toString() -> tell("The two passwords weren't the same.")
                    else -> {
                        secret = p.toCharArray()
                        if (new) startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE, "character-chat-${java.time.LocalDate.now()}.backup"), 1)
                        else chosen?.let { work("Bringing back your chats…", { Backups.restore(app, it, secret!!) }) { ok -> if (ok) Backups.restart(this) } }
                    }
                }
            }.show()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        super.onActivityResult(code, result, data)
        val uri = data?.data ?: return
        if (code == 1) work("Saving the backup…", { Backups.save(app, uri, secret!!) }) { if (it) tell("Your backup is saved.") }
        if (code == 2) ask("This replaces the chats and characters that are on this phone now.", "Continue") { chosen = uri; password(false) }
    }

    private fun work(text: String, what: () -> Unit, done: (Boolean) -> Unit) {
        val d = AlertDialog.Builder(this).setMessage(text).setCancelable(false).show()
        Thread {
            val e = runCatching(what).exceptionOrNull()
            secret?.fill(' ')
            runOnUiThread { if (!isDestroyed) { d.dismiss(); if (e != null) tell(if (e is IllegalArgumentException) e.message ?: "That didn't work." else "That didn't work. The file couldn't be read or written."); done(e == null) } }
        }.start()
    }
}
