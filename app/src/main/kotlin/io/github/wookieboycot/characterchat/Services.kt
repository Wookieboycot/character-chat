package io.github.wookieboycot.characterchat

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder

private fun Service.note(title: String, text: String, open: Class<*>, progress: Float? = null): Notification {
    val tap = PendingIntent.getActivity(this, 2, Intent(this, open), PendingIntent.FLAG_IMMUTABLE)
    val b = Notification.Builder(this, App.WORK).setSmallIcon(R.drawable.ic_chat).setContentTitle(title).setContentText(text)
        .setContentIntent(tap).setOngoing(true).setOnlyAlertOnce(true)
    if (progress != null) b.setProgress(1000, (progress * 1000).toInt(), progress <= 0f)
    return b.build()
}

/** Keeps the app awake while a model is loaded, so a reply can finish and the memory is given back on time. */
class BrainService : Service() {
    override fun onBind(i: Intent?): IBinder? = null
    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        val (title, text) = when (app.brain.state) {
            is BrainState.Loading -> "Getting ready" to "Loading the AI into memory"
            is BrainState.Writing -> "Writing a reply" to "Everything happens on your phone"
            else -> "Ready to chat" to "The AI unloads by itself soon"
        }
        startForeground(1, note(title, text, ChatActivity::class.java), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        val s = app.brain.state
        if (s is BrainState.Off || s is BrainState.Problem) stopSelf()
        return START_NOT_STICKY
    }
    override fun onTaskRemoved(i: Intent?) { if (!app.brain.busy) app.brain.unload() }
}

class DownloadService : Service() {
    private val show = { app.downloads.active?.let { startForeground(2, build(it), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) }; Unit }
    override fun onBind(i: Intent?): IBinder? = null
    override fun onCreate() { app.listen(show) }
    override fun onDestroy() { app.ignore(show) }

    private fun build(m: Model): Notification {
        val s = app.downloads.state(m)
        val part = when (s) { is DownloadState.Running -> s.done.toFloat() / s.total.coerceAtLeast(1); is DownloadState.Checking -> s.part; else -> 0f }
        return note(if (s is DownloadState.Checking) "Checking ${m.name}" else "Downloading ${m.name}", "${(part * 100).toInt()}%", SettingsActivity::class.java, part)
    }

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        val m = Models.byId(i?.getStringExtra("model"))
        if (m == null) { stopSelf(); return START_NOT_STICKY }
        startForeground(2, build(m), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        if (app.downloads.active == null) Thread({
            app.downloads.run(m)
            app.main.post { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }
        }, "download").start()
        return START_NOT_STICKY
    }
    override fun onTimeout(startId: Int, type: Int) { app.downloads.cancel() }
}
