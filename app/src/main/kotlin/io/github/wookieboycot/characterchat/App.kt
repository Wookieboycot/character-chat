package io.github.wookieboycot.characterchat

import android.app.Activity
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper

class App : Application() {
    lateinit var prefs: Prefs; private set
    lateinit var store: Store; private set
    lateinit var net: Net; private set
    lateinit var downloads: Downloads; private set
    lateinit var brain: Brain; private set
    lateinit var updater: Updater; private set
    lateinit var pictures: Pictures; private set
    lateinit var weather: Weather; private set
    lateinit var lock: Lock; private set
    lateinit var voice: Voice; private set
    private val paint = java.util.WeakHashMap<Activity, String>() // the colors that each open screen was made with
    private var repainted = 0L
    val main = Handler(Looper.getMainLooper())
    private val listeners = LinkedHashSet<() -> Unit>()
    private var started = 0
    val visible get() = started > 0

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this); store = Store(this); net = Net(store, prefs)
        pictures = Pictures(this); downloads = Downloads(this); weather = Weather(this); lock = Lock(this); voice = Voice(this); brain = Brain(this).apply { checkLastEnd() }; updater = Updater(this)
        prefs.applyDark(this)
        getSystemService(NotificationManager::class.java).createNotificationChannels(listOf(
            NotificationChannel(WORK, "Working in the background", NotificationManager.IMPORTANCE_LOW),
            NotificationChannel(REPLIES, "Replies", NotificationManager.IMPORTANCE_HIGH),
        ))
        registerReceiver(object : android.content.BroadcastReceiver() {
            override fun onReceive(c: android.content.Context, i: android.content.Intent) { brain.settle(); changed() }
        }, android.content.IntentFilter(android.os.PowerManager.ACTION_POWER_SAVE_MODE_CHANGED), RECEIVER_NOT_EXPORTED)
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(a: Activity) { 
                if (started++ == 0) { lock.coming(); brain.settle() }
                repaint(a)
                a.setRecentsScreenshotEnabled(!prefs.lock)
                if (!lock.open && a !is LockActivity) { a.window.decorView.alpha = 0f; a.startActivity(android.content.Intent(a, LockActivity::class.java)) }
            }
            override fun onActivityStopped(a: Activity) { if (--started == 0) { lock.leaving(); voice.stop(); brain.settle() } }
            override fun onActivityCreated(a: Activity, b: Bundle?) { paint[a] = colors(a) }
            override fun onActivityResumed(a: Activity) { repaint(a); if (lock.open) a.window.decorView.alpha = 1f }
            override fun onActivityPaused(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
    }

    private fun colors(c: android.content.Context): String {
        val night = c.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES
        return "$night ${night && prefs.black}"
    }
    /** A screen that waited behind another one while the colors changed is made again. The pause makes sure this can't go round in circles. */
    private fun repaint(a: Activity) {
        val now = android.os.SystemClock.elapsedRealtime()
        if (paint[a] == null || paint[a] == colors(this) || now - repainted < 1500) return
        repainted = now; a.recreate()
    }

    private val tell = Runnable { listeners.toList().forEach { it() } }
    /** Can be called from any thread. Several calls in a row reach the screen as one. */
    fun changed() { main.removeCallbacks(tell); main.post(tell) }
    fun listen(f: () -> Unit) { listeners.add(f) }
    fun ignore(f: () -> Unit) { listeners.remove(f) }

    companion object { const val WORK = "work"; const val REPLIES = "replies" }
}

val android.content.Context.app get() = applicationContext as App
