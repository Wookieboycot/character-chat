package io.github.wookieboycot.characterchat

import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.os.BatteryManager
import android.os.Debug
import android.os.PowerManager
import java.util.concurrent.Executors

sealed interface BrainState {
    data object Off : BrainState
    data class Loading(val done: Float) : BrainState
    data object On : BrainState
    data object Writing : BrainState
    data class Problem(val why: String) : BrainState
}

data class SpeedRow(val threads: Int, val readPerSecond: Double, val writePerSecond: Double)
data class SpeedResult(val model: String, val loadSeconds: Double, val ramBefore: Double, val ramLoaded: Double, val ramAfter: Double,
                       val rows: List<SpeedRow>, val heatBefore: Float, val heatAfter: Float, val battery: Int, val thermal: Int)

/** Loads a model when there is something to write, writes the replies, and lets go of the memory afterwards. */
class Brain(private val app: App) {
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "brain") }
    // Only the worker thread changes these two.
    private var handle = 0L
    private var loaded: Model? = null
    @Volatile private var running = 0L // the same handle, for cancel() from another thread
    @Volatile var state: BrainState = BrainState.Off
        private set
    @Volatile private var ticket = 0 // stop() changes it, and work that started with an older one gives up
    private var mine = 0
    private val stopping get() = ticket != mine
    @Volatile private var asked = false
    private val startedFrom = HashMap<Long, Long>() // the oldest text that the model saw last time, for each character

    val model get() = Models.byId(app.prefs.model)?.takeIf { app.downloads.ready(it) }
    val busy get() = state is BrainState.Loading || state is BrainState.Writing

    private fun set(s: BrainState) { state = s; app.changed(); app.main.post { service(s) } }

    private fun service(s: BrainState) {
        val on = Intent(app, BrainService::class.java)
        if (s is BrainState.Off || s is BrainState.Problem) app.stopService(on)
        else runCatching { app.startForegroundService(on) } // refused when the app is in the background, and then it isn't needed
    }

    fun threads(m: Model): Int {
        val cores = Runtime.getRuntime().availableProcessors()
        return app.prefs.threads(m).takeIf { it in 1..cores } ?: (cores - 2).coerceIn(2, 6)
    }

    /** Writes a reply to everything that has no answer yet. [force] skips the check for free memory. */
    fun reply(person: Long, force: Boolean = false) {
        if (asked) return
        asked = true
        val now = ticket
        worker.execute {
            mine = now
            if (stopping) return@execute
            try {
                var upTo: Long? = null
                do {
                    asked = false
                    val m = model ?: return@execute set(BrainState.Off)
                    if (!load(m, force)) return@execute
                    upTo = write(person, m, upTo)
                } while (upTo != null && !stopping && state !is BrainState.Problem)
                if (state is BrainState.Problem) free() else set(BrainState.On)
            } catch (e: Exception) { free(); set(BrainState.Problem("Something went wrong while writing. Tap to try again")) }
            finally { app.main.post { settle() } }
        }
    }

    /** Stops the reply that is being written. The texts that are already sent stay. */
    fun stop() = synchronized(this) { ticket++; asked = false; if (running != 0L) NativeEngine.cancel(running) }

    private fun load(m: Model, force: Boolean): Boolean {
        if (loaded == m && handle != 0L) return true
        free()
        NativeEngine.problem?.let { set(BrainState.Problem(it)); return false }
        val memory = memory()
        if (!force && (memory.lowMemory || memory.availMem / 1e9 < m.needsFreeGb)) {
            val other = if (m == Models.stheno) " or switch to Qwen3.5 4B" else ""
            set(BrainState.Problem("Only %.1f GB of RAM is free, and %s needs about %.1f GB. Close some apps%s, or tap to try anyway".format(memory.availMem / 1e9, m.name, m.needsFreeGb, other)))
            return false
        }
        set(BrainState.Loading(0f))
        val h = NativeEngine.create()
        var shown = 0f
        val problem = NativeEngine.load(h, m.file(app.downloads.folder).path.toByteArray(), m.context, threads(m), object : NativeEngine.Progress {
            override fun onProgress(done: Float): Boolean {
                if (done - shown > 0.05f) { shown = done; set(BrainState.Loading(done)) }
                return !stopping
            }
        })
        if (problem.isNotEmpty()) {
            NativeEngine.destroy(h)
            set(if (stopping) BrainState.Off else BrainState.Problem("$problem. Tap to try again"))
            return false
        }
        handle = h; running = h; loaded = m
        return true
    }

    private fun free() {
        if (handle == 0L) return
        synchronized(this) { running = 0L }
        NativeEngine.destroy(handle)
        handle = 0L; loaded = null
    }

    /**
     * Returns the newest text that the reply answers, or null when there was nothing to answer.
     * [after] is what the previous round returned: texts that arrived while it was writing are newer than that.
     */
    private fun write(person: Long, m: Model, after: Long?): Long? {
        val stored = app.store.messages(person, 400)
        val open = if (after == null) stored.takeLastWhile { it.fromMe } else stored.filter { it.fromMe && it.id > after }
        val last = open.lastOrNull() ?: return null
        set(BrainState.Writing)
        val who = app.store.person(person)
        val texts = stored.filter { it !in open } + open // they can sit between the texts of the reply they interrupted
        val system = Prompt.system(who.name, who.about)
        val turns = texts.map { Turn(it.fromMe, it.text) }
        val room = m.context - REPLY_TOKENS - 16
        val start = Prompt.startThatFits(turns, texts.indexOfFirst { it.id >= (startedFrom[person] ?: 0) }.coerceAtLeast(0), room) {
            NativeEngine.count(handle, Prompt.build(m.format, system, it).toByteArray())
        }
        startedFrom[person] = texts[start].id
        val reply = ReplySplitter(who.name) { text ->
            app.store.add(person, false, text)
            app.changed()
            if (!app.visible) notify(who, text)
        }
        val problem = generate(m, Prompt.build(m.format, system, turns.drop(start)), REPLY_TOKENS, DoubleArray(6)) { !stopping && reply.add(it) }
        if (!stopping) reply.finish()
        if (problem.isNotEmpty()) set(BrainState.Problem("$problem. Tap to try again"))
        else if (!stopping && reply.sent == 0) set(BrainState.Problem("${who.name} didn't know what to say. Tap to try again"))
        return last.id
    }

    private fun generate(m: Model, prompt: String, most: Int, stats: DoubleArray, onPiece: (ByteArray) -> Boolean) =
        NativeEngine.generate(handle, prompt.toByteArray(), m.temp, m.topK, m.topP, m.minP, m.repeat, most,
            object : NativeEngine.Pieces { override fun onPiece(piece: ByteArray) = onPiece(piece) }, stats)

    // ---- letting go of the memory ----

    private val unloadLater = Runnable { unload() }
    private val watch = object : Runnable {
        override fun run() {
            if (state != BrainState.On) return
            if (memory().lowMemory) unload() else app.main.postDelayed(this, 15_000)
        }
    }

    /** Decides when to unload. Runs on the main thread whenever something changes. */
    fun settle() {
        app.main.removeCallbacks(unloadLater); app.main.removeCallbacks(watch)
        if (state != BrainState.On) return
        app.main.postDelayed(watch, 15_000)
        val saver = app.getSystemService(PowerManager::class.java).isPowerSaveMode
        val how = if (saver) Unload.AFTER_REPLY else app.prefs.unload
        when {
            how == Unload.AFTER_REPLY -> unload()
            app.visible -> Unit
            how == Unload.WHILE_OPEN -> unload()
            else -> app.main.postDelayed(unloadLater, app.prefs.unloadMinutes * 60_000L)
        }
    }

    fun unload() { worker.execute { if (!asked) { free(); set(BrainState.Off) } } }
    fun clearProblem() { if (state is BrainState.Problem) unload() }

    // ---- speed test ----

    fun test(m: Model, onStep: (String) -> Unit, onDone: (SpeedResult?, String?) -> Unit) {
        val now = ticket
        worker.execute {
            mine = now
            free()
            Thread.sleep(500)
            val before = ram(); val heat = heat()
            onStep("Loading ${m.name}…")
            val t = System.nanoTime()
            if (!load(m, true)) { val why = (state as? BrainState.Problem)?.why; return@execute onDone(null, why ?: "Stopped") }
            val loadTime = (System.nanoTime() - t) / 1e9
            set(BrainState.Writing)
            val cores = Runtime.getRuntime().availableProcessors()
            val rows = ArrayList<SpeedRow>()
            var ramLoaded = 0.0
            val chat = (1..14).flatMap { listOf(Turn(true, "Tell me about day $it of the trip, and what you ate."), Turn(false, "Day $it was long but good. We walked by the lake and split a plate of fries.")) } + Turn(true, "Describe the whole trip again in one very long text.")
            val prompt = Prompt.build(m.format, Prompt.system("Sam", "Sam likes to travel and never writes short texts."), chat)
            for (n in listOf(2, 4, 6, 8).filter { it <= cores }) {
                if (stopping) break
                onStep("Testing with $n processor cores…")
                NativeEngine.setThreads(handle, n); NativeEngine.forget(handle)
                val s = DoubleArray(6)
                val problem = generate(m, prompt, 48, s) { !stopping }
                if (problem.isNotEmpty()) break
                ramLoaded = maxOf(ramLoaded, ram())
                rows += SpeedRow(n, (s[0] - s[1]) / (s[3] / 1000).coerceAtLeast(0.001), s[2] / (s[4] / 1000).coerceAtLeast(0.001))
            }
            val heatAfter = heat()
            free(); set(BrainState.Off)
            Thread.sleep(1000)
            val battery = app.getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            val thermal = app.getSystemService(PowerManager::class.java).currentThermalStatus
            onDone(SpeedResult(m.name, loadTime, before, ramLoaded, ram(), rows, heat, heatAfter, battery, thermal), null)
        }
    }

    private fun memory() = ActivityManager.MemoryInfo().also { app.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
    private fun ram() = Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }.totalPss / 1e6
    private fun heat() = (app.registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10f

    private fun notify(who: Person, text: String) {
        val open = PendingIntent.getActivity(app, 1, Intent(app, ChatActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(app, App.REPLIES).setSmallIcon(R.drawable.ic_chat).setContentTitle(who.name).setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text)).setAutoCancel(true).setContentIntent(open)
            .setVisibility(Notification.VISIBILITY_PRIVATE).build()
        app.getSystemService(NotificationManager::class.java).notify(REPLY_NOTE, n)
    }

    companion object { const val REPLY_TOKENS = 220; const val REPLY_NOTE = 10 }
}
