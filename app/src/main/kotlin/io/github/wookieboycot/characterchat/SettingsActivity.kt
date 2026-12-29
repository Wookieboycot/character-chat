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
import android.widget.Switch

class SettingsActivity : Activity() {
    private lateinit var look: Look
    private lateinit var body: LinearLayout
    private val updates = ArrayList<() -> Unit>()
    private val refresh = { updates.forEach { it() } }

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        look = Look(this)
        body = page("Settings", look)

        title("AI model", "Both can stay on your phone. Only one is loaded at a time.")
        Models.all.forEach(::model)

        title("Memory use", "In power saver, the model always unloads after each reply.")
        val unload = link("") { chooseUnload() }
        updates += { unload(when (app.prefs.unload) {
            Unload.AFTER_REPLY -> "Unload after each reply"
            Unload.AFTER_LEAVING -> "Unload ${app.prefs.unloadMinutes} minute${if (app.prefs.unloadMinutes == 1) "" else "s"} after you leave the app"
            Unload.WHILE_OPEN -> "Stay loaded while the app is open"
        }) }
        link("Test speed, RAM and heat") { startActivity(Intent(this, SpeedActivity::class.java)) }

        title("Internet", "Chats never leave your phone. The app only connects for models and updates.")
        switch("Offline", "Blocks every connection this app can make", { app.prefs.offline }) { app.prefs.offline = it; app.changed() }
        link("See every connection") { startActivity(Intent(this, LogActivity::class.java)) }

        title("Updates", "This is version ${app.updater.current.versionName}.")
        switch("Check when I open the app", "Once a day at most", { app.prefs.autoUpdate }) { app.prefs.autoUpdate = it }
        updateRow()
        refresh()
    }

    override fun onStart() { super.onStart(); app.listen(refresh); refresh() }
    override fun onStop() { super.onStop(); app.ignore(refresh) }

    private fun title(text: String, under: String) {
        body.addView(label(text, 19, look.text, true), lp(FILL, WRAP, top = dp(26)))
        body.addView(label(under, 14, look.soft), lp(FILL, WRAP, top = dp(3), bottom = dp(10)))
    }

    private fun link(text: String, onTap: () -> Unit): (String) -> Unit {
        val v = label(text, 16, look.text).apply {
            background = press(round(look.theirs, 16), look); setPadding(dp(16), dp(15), dp(16), dp(15)); setOnClickListener { onTap() }
        }
        body.addView(v, lp(FILL, WRAP, bottom = dp(8)))
        return { v.text = it }
    }

    private fun switch(text: String, under: String, get: () -> Boolean, set: (Boolean) -> Unit) {
        val s = Switch(this).apply { isClickable = false; isFocusable = false; contentDescription = text }
        body.addView(row(this).apply {
            background = press(round(look.theirs, 16), look); setPadding(dp(16), dp(12), dp(14), dp(12))
            addView(column(context).apply { addView(label(text, 16, look.text)); addView(label(under, 13, look.soft)) }, lp(0, WRAP, 1f, right = dp(12)))
            addView(s)
            setOnClickListener { set(!get()); s.isChecked = get() }
        }, lp(FILL, WRAP, bottom = dp(8)))
        updates += { s.isChecked = get() }
    }

    private fun model(m: Model) {
        val status = label("", 13, look.soft)
        val main = button("", look, true) {}
        val delete = button("Delete", look) { confirmDelete(m) }
        body.addView(column(this).apply {
            background = round(look.theirs, 18); setPadding(dp(16), dp(14), dp(16), dp(14))
            addView(label(m.name, 17, look.text, true)); addView(label(m.note, 14, look.text)); addView(status, lp(FILL, WRAP, top = dp(4)))
            addView(row(context).apply { addView(main, lp(0, WRAP, 1f)); addView(delete, lp(WRAP, WRAP, left = dp(8))) }, lp(FILL, WRAP, top = dp(12)))
        }, lp(FILL, WRAP, bottom = dp(10)))
        updates += {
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
            if (i == Unload.AFTER_LEAVING.ordinal) minutes()
        }.setNegativeButton("Cancel", null).show()
    }

    private fun minutes() {
        val box = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER; setText("${app.prefs.unloadMinutes}"); selectAll() }
        val holder = LinearLayout(this).apply { setPadding(dp(20), dp(12), dp(20), 0); addView(box, lp(FILL, WRAP)) }
        AlertDialog.Builder(this).setTitle("Minutes after leaving (1 to 240)").setView(holder).setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ -> box.text.toString().toIntOrNull()?.let { app.prefs.unloadMinutes = it }; app.brain.settle(); refresh() }.show()
    }

    private fun updateRow() {
        val text = link("Check for updates") {
            when (val s = app.updater.state) {
                is UpdateState.Found -> AlertDialog.Builder(this).setTitle("Version ${s.update.name}").setMessage((s.update.notes.joinToString("\n") { "• $it" }.ifEmpty { "No notes for this version." }) + "\n\nDownload size: %.1f MB".format(s.update.size / 1e6))
                    .setNegativeButton("Later", null).setPositiveButton("Install") { _, _ -> install(s.update) }.show()
                is UpdateState.Checking, is UpdateState.Getting -> Unit
                else -> app.updater.check()
            }
        }
        updates += { text(when (val s = app.updater.state) {
            is UpdateState.Idle -> "Check for updates"
            is UpdateState.Checking -> "Checking…"
            is UpdateState.Newest -> s.text + ". Check again"
            is UpdateState.Found -> "Version ${s.update.name} is ready. See what's new"
            is UpdateState.Getting -> "Downloading the update: ${(s.part * 100).toInt()}%"
            is UpdateState.Failed -> s.why + ". Try again"
        }) }
    }

    private fun install(u: Update) {
        if (packageManager.canRequestPackageInstalls()) return app.updater.install(u)
        AlertDialog.Builder(this).setMessage("Android needs your permission first. On the next screen, allow Character Chat to install apps, then come back and tap Install again.")
            .setNegativeButton("Cancel", null).setPositiveButton("Open settings") { _, _ ->
                startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, android.net.Uri.parse("package:$packageName")))
            }.show()
    }

    private fun tell(text: String) { AlertDialog.Builder(this).setMessage(text).setPositiveButton("OK", null).show() }
}
