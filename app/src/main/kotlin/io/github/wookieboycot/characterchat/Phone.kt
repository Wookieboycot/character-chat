package io.github.wookieboycot.characterchat

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.MediaMetadata
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.BatteryManager
import android.provider.CalendarContract
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Reads notifications from the apps that were chosen. Everything else is let go of right here and never saved. */
class NoticeService : NotificationListenerService() {
    override fun onNotificationPosted(s: StatusBarNotification) {
        val from = s.packageName
        if (from == packageName) return
        val x = s.notification.extras
        fun part(k: String) = x.getCharSequence(k)?.toString().orEmpty()
        val title = part(Notification.EXTRA_CONVERSATION_TITLE).ifEmpty { part(Notification.EXTRA_TITLE) }
        val text = part(Notification.EXTRA_TEXT).ifEmpty { part(Notification.EXTRA_BIG_TEXT) }
        if (app.prefs.weatherFrom == WeatherFrom.APP && from == app.prefs.weatherApp) app.weather.fromApp(listOf(title, text, part(Notification.EXTRA_SUB_TEXT)))
        val wanted = app.store.people().filter { from in it.aware.apps }
        if (wanted.isEmpty() || !s.isClearable || s.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (s.notification.category in listOf(Notification.CATEGORY_TRANSPORT, Notification.CATEGORY_SERVICE, Notification.CATEGORY_PROGRESS, Notification.CATEGORY_SYSTEM)) return
        // Android 15 and newer hide sign-in codes themselves, and what is left says nothing.
        val hidden = android.content.res.Resources.getSystem().run { getIdentifier("redacted_notification_message", "string", "android").let { if (it == 0) null else getString(it) } }
        if (title.isBlank() && text.isBlank() || text == hidden && hidden.isNotEmpty() || Around.hasCode("$title $text")) return
        val now = System.currentTimeMillis()
        for (p in wanted) {
            val rule = p.aware.apps.getValue(from)
            val n = Around.trim(Notice(0, p.id, from, Phone.label(this, from), title, text, now, now = rule.now), rule.much)
            app.store.setNotices(p.id, Around.queue(app.store.notices(p.id), n, app.prefs.queueMost, app.prefs.forgetNotices, now))
        }
        if (wanted.any { it.aware.apps.getValue(from).now }) app.brain.poke()
    }
}

/** What the phone itself can tell. Nothing here uses the internet. */
object Phone {
    fun listener(c: Context) = ComponentName(c, NoticeService::class.java)
    fun canRead(c: Context) = c.getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(listener(c))
    fun has(c: Context, permission: String) = c.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    fun label(c: Context, app: String): String = runCatching { c.packageManager.run { getApplicationLabel(getApplicationInfo(app, 0)).toString() } }.getOrDefault(app)
    fun canSeeOpenApp(c: Context) = c.getSystemService(android.app.AppOpsManager::class.java).checkOpNoThrow(android.app.AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), c.packageName) == android.app.AppOpsManager.MODE_ALLOWED
    /** Whether one of the chosen games is on the screen right now. */
    fun playing(app: App): Boolean {
        val games = app.prefs.games
        if (games.isEmpty() || !canSeeOpenApp(app) || !app.getSystemService(android.os.PowerManager::class.java).isInteractive) return false
        val now = System.currentTimeMillis()
        val all = app.getSystemService(android.app.usage.UsageStatsManager::class.java).queryEvents(now - 6 * 3600_000L, now) ?: return false
        val e = android.app.usage.UsageEvents.Event(); var last = ""
        while (all.getNextEvent(e)) if (e.eventType == android.app.usage.UsageEvents.Event.ACTIVITY_RESUMED) last = e.packageName
        return last in games
    }
    /** The apps that have an icon on the home screen, by name. */
    fun apps(c: Context): List<Pair<String, String>> = c.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        .map { it.activityInfo.packageName to it.loadLabel(c.packageManager).toString() }.filter { it.first != c.packageName }.distinctBy { it.first }.sortedBy { it.second.lowercase() }

    /** Everything that [p] may know right now, as short lines. Not for the main thread. */
    fun facts(app: App, p: Person): List<String> {
        val a = p.aware
        val out = ArrayList<String>()
        fun add(on: Boolean, f: () -> List<String>) { if (on) out += runCatching(f).getOrDefault(emptyList()).map { Prompt.clean(it).replace('\n', ' ').take(200) } }
        add(a.weather) { listOfNotNull(app.weather.words()?.let { "Weather: $it" }) }
        add(a.battery) { battery(app) }
        add(a.music) { listOfNotNull(music(app)?.let { "Listening to $it" }) }
        add(a.calendar) { calendar(app) }
        add(a.steps) { listOfNotNull(steps(app)?.let { "Walked about $it steps today" }) }
        add(a.days) { Around.days(LocalDate.now(), Locale.getDefault().country == "US", app.prefs.birthday, p.birthday) }
        return out
    }

    private fun battery(app: App): List<String> {
        val b = app.getSystemService(BatteryManager::class.java)
        return listOf("Phone battery at ${b.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)}%" + if (b.isCharging) ", charging" else "")
    }

    private fun music(app: App): String? {
        if (!canRead(app)) return null
        val on = app.getSystemService(MediaSessionManager::class.java).getActiveSessions(listener(app)).firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: return null
        val title = on.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() } ?: return null
        return "\"$title\"" + (on.metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST)?.takeIf { it.isNotBlank() }?.let { " by $it" } ?: "")
    }

    /** What is left of today, and tomorrow. */
    private fun calendar(app: App): List<String> {
        if (!has(app, Manifest.permission.READ_CALENDAR)) return emptyList()
        val zone = ZoneId.systemDefault(); val today = LocalDate.now(); val now = System.currentTimeMillis()
        val end = today.plusDays(2).atStartOfDay(zone).toInstant().toEpochMilli()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also { ContentUris.appendId(it, now); ContentUris.appendId(it, end) }.build()
        val time = android.text.format.DateFormat.getTimeFormat(app)
        return app.contentResolver.query(uri, arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.ALL_DAY, CalendarContract.Instances.END), null, null, CalendarContract.Instances.BEGIN).use { c ->
            buildList { while (c != null && c.moveToNext() && size < 6) {
                val title = c.getString(0)?.takeIf { it.isNotBlank() } ?: continue
                val begin = c.getLong(1); val whole = c.getInt(2) == 1
                // Events for a whole day are kept in another time zone.
                val day = Instant.ofEpochMilli(begin).atZone(if (whole) java.time.ZoneOffset.UTC else zone).toLocalDate()
                if (whole && day != today && day != today.plusDays(1)) continue
                val word = if (day == today.plusDays(1)) "Tomorrow" else "Today"
                add("Calendar: $title, " + when { whole -> "$word, all day"; begin <= now -> "going on now until ${time.format(java.util.Date(c.getLong(3)))}"; else -> "$word at ${time.format(java.util.Date(begin))}" })
            } }
        }
    }

    /** The phone only counts steps since it was switched on, so the count at the start of the day has to be remembered. */
    private fun steps(app: App): Int? {
        if (!has(app, Manifest.permission.ACTIVITY_RECOGNITION)) return null
        val m = app.getSystemService(SensorManager::class.java)
        val sensor = m.getDefaultSensor(Sensor.TYPE_STEP_COUNTER) ?: return null
        val got = CountDownLatch(1); var total = -1
        val l = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) { total = e.values[0].toInt(); got.countDown() }
            override fun onAccuracyChanged(s: Sensor, a: Int) {}
        }
        m.registerListener(l, sensor, SensorManager.SENSOR_DELAY_NORMAL, app.main)
        got.await(1500, TimeUnit.MILLISECONDS); m.unregisterListener(l)
        if (total < 0) return null
        val (count, note) = Steps.today(app.prefs.steps, LocalDate.now().toEpochDay(), total)
        app.prefs.steps = note
        return count?.takeIf { it > 0 }
    }
}

object Steps {
    /** [note] is "day,start of the day,last count". Returns the steps of today, when they are known, and the next note. */
    fun today(note: String?, day: Long, total: Int): Pair<Int?, String> {
        val old = note?.split(',')?.mapNotNull { it.toLongOrNull() }?.takeIf { it.size == 3 }
        val start = when {
            old == null || total < old[2] -> total.toLong() // new, or the phone was switched off in between
            old[0] == day -> old[1]
            old[0] == day - 1 -> old[2]
            else -> total.toLong()
        }
        return (total - start).toInt().takeIf { it > 0 } to "$day,$start,$total"
    }
}
