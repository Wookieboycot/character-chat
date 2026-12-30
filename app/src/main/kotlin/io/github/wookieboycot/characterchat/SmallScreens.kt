package io.github.wookieboycot.characterchat

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import android.text.format.DateUtils
import android.view.View
import android.view.WindowManager

/** Every connection the app has made, newest first. */
class LogActivity : Activity() {
    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        val look = Look(this)
        val body = page("Connections", look)
        val all = app.store.netLog()
        if (all.isEmpty()) body.addView(label("The app hasn't connected to anything.", 16, look.soft), lp(FILL, WRAP, top = dp(20)))
        for (e in all) body.addView(column(this).apply {
            background = round(look.theirs, 14); setPadding(dp(14), dp(10), dp(14), dp(10))
            addView(label(e.host, 15, look.text, true)); addView(label("${e.why}. ${e.result}.", 13, look.soft))
            addView(label(DateUtils.formatDateTime(context, e.time, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_ALL), 12, look.soft))
        }, lp(FILL, WRAP, top = dp(8)))
        if (all.isNotEmpty()) body.addView(button("Clear the list", look) { app.store.clearNetLog(); recreate() }, lp(FILL, WRAP, top = dp(16)))
    }
}

/** Measures each model on this phone, and keeps the fastest number of processor cores. */
class SpeedActivity : Activity() {
    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        val look = Look(this)
        val body = page("Speed test", look)
        body.addView(label("Takes a few minutes for each model. Keep the app open, and unplug the phone for a fair heat reading.", 15, look.soft), lp(FILL, WRAP, top = dp(8), bottom = dp(12)))
        val step = label("", 15, look.text, true)
        val result = label("", 14, look.text).apply { setTextIsSelectable(true); typeface = android.graphics.Typeface.MONOSPACE; textSize = 13f }
        val copy = button("Copy the results", look) { getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Speed test", result.text)) }.apply { visibility = View.GONE }
        val ready = Models.all.filter { app.downloads.ready(it) }
        val buttons = ready.map { m -> button("Test ${m.name}", look, true) {} }
        fun enable(on: Boolean) { buttons.forEach { it.isEnabled = on; it.alpha = if (on) 1f else 0.5f }; if (on) window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
        ready.forEachIndexed { i, m ->
            buttons[i].setOnClickListener {
                if (app.brain.busy) { step.text = "Wait until the reply is finished"; return@setOnClickListener }
                enable(false)
                app.brain.test(m, { s -> runOnUiThread { step.text = s } }) { r, why -> runOnUiThread {
                    enable(true)
                    if (r == null) { step.text = why; return@runOnUiThread }
                    val best = r.rows.maxByOrNull { it.writePerSecond }
                    val reads = r.rows.maxByOrNull { it.readPerSecond }
                    if (best != null && reads != null) app.prefs.setThreads(m, best.threads, reads.threads)
                    step.text = if (best == null) "The test didn't finish" else "Done. ${m.name} now writes with ${best.threads} cores and reads with ${reads?.threads}"
                    result.text = report(r) + (if (result.text.isEmpty()) "" else "\n\n${result.text}")
                    copy.visibility = View.VISIBLE
                } }
            }
            body.addView(buttons[i], lp(FILL, WRAP, bottom = dp(8)))
        }
        if (ready.isEmpty()) step.text = "Download a model in Settings first."
        body.addView(step, lp(FILL, WRAP, top = dp(12), bottom = dp(12))); body.addView(result); body.addView(copy, lp(FILL, WRAP, top = dp(16)))
    }
    override fun onStop() { super.onStop(); if (!isChangingConfigurations) app.brain.stop() }

    private fun report(r: SpeedResult) = buildString {
        append("${r.model}\n")
        append("Own copy       ${if (r.ownCopy) "yes" else "no, read from its file"}\n")
        append("Load time      %.1f s\n".format(r.loadSeconds))
        append("RAM before     %.2f GB\n".format(r.ramBefore))
        append("RAM loaded     %.2f GB\n".format(r.ramLoaded))
        append("RAM after      %.2f GB\n".format(r.ramAfter))
        append("Battery heat   %.1f -> %.1f C\n".format(r.heatBefore, r.heatAfter))
        append("Battery        ${r.battery}%\n")
        append("Heat limit     ${listOf("none", "light", "moderate", "severe", "critical", "emergency", "shutdown").getOrElse(r.thermal) { "?" }}\n")
        for (s in r.rows) append("${s.threads} cores  reads %.0f, writes %.1f tokens/s\n".format(s.readPerSecond, s.writePerSecond))
    }.trimEnd()
}
