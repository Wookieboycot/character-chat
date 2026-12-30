package io.github.wookieboycot.characterchat

import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.os.BatteryManager
import android.os.Debug
import android.os.PowerManager
import java.time.ZoneId
import java.util.concurrent.Executors

sealed interface BrainState {
    data object Off : BrainState
    data class Loading(val done: Float) : BrainState
    data object On : BrainState
    data object Writing : BrainState
    data object Learning : BrainState
    data class Problem(val why: String) : BrainState
}

/** What a chat shows under the name. */
data class Status(val text: String, val canHurry: Boolean = false)

data class SpeedRow(val threads: Int, val readPerSecond: Double, val writePerSecond: Double)
data class SpeedResult(val model: String, val loadSeconds: Double, val ramBefore: Double, val ramLoaded: Double, val ramAfter: Double,
                       val rows: List<SpeedRow>, val heatBefore: Float, val heatAfter: Float, val battery: Int, val thermal: Int, val ownCopy: Boolean)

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
    @Volatile private var jobs = 0 // rounds that are waiting or running
    private var learnJobs = 0 // main thread only
    @Volatile private var stopLearning = false
    @Volatile private var learnAgainAt = 0L
    @Volatile var writingAs = 0L
        private set
    private val startedFrom = HashMap<Long, Long>() // the oldest text that the model saw last time, for each character
    private val failed = java.util.concurrent.ConcurrentHashMap<Long, Long>() // the text that a reply failed on; it isn't tried again by itself
    private val firstFailed = java.util.concurrent.ConcurrentHashMap<Long, Long>() // when texting first didn't work
    private val states = java.io.File(app.noBackupFilesDir, "ready").apply { mkdirs() }

    val model get() = Models.byId(app.prefs.model)?.takeIf { app.downloads.ready(it) }
    val busy get() = state is BrainState.Loading || state is BrainState.Writing || state is BrainState.Learning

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

    /** Reading gains more from extra cores than writing does, so it has its own number. */
    private fun readThreads(m: Model) = app.prefs.readThreads(m).takeIf { it in 1..Runtime.getRuntime().availableProcessors() } ?: threads(m)

    // ---- deciding when to reply ----

    fun saving(): Boolean {
        if (app.getSystemService(PowerManager::class.java).isPowerSaveMode) return true
        val below = app.prefs.saverBelow
        if (below == 0) return false
        val b = app.getSystemService(BatteryManager::class.java)
        return b.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) < below && !b.isCharging
    }
    fun timing(p: Person) = if (saving()) p.saverTiming ?: app.prefs.saverTiming else p.timing ?: app.prefs.timing
    fun quiet(p: Person) = p.quiet ?: app.prefs.quiet

    private fun due(p: Person, waiting: List<Message>): Long? =
        Plan.due(waiting.first().time, waiting.last().time, System.currentTimeMillis(), timing(p), quiet(p), app.visible, waiting.first().id, ZoneId.systemDefault())

    /** When this character may text first. */
    private fun first(p: Person, now: Long): Long? {
        val t = timing(p)
        if (t.first == 0) return null
        val zone = ZoneId.systemDefault()
        val day = java.time.LocalDate.now(zone).atStartOfDay(zone).toInstant().toEpochMilli()
        val all = app.store.firsts(p.id, day - Around.DAY)
        val last = app.store.messages(p.id, 1).lastOrNull()?.time ?: 0
        val urgent = Around.fresh(app.store.notices(p.id), now, app.prefs.forgetNotices).filter { it.now && it.told == 0L }.minOfOrNull { it.time }
        val at = Plan.first(t, quiet(p), now, all.count { it >= day }, all.firstOrNull() ?: 0, last, app.store.unanswered(p.id), urgent, app.visible, p.id, zone) ?: return null
        return maxOf(at, (firstFailed[p.id] ?: 0) + 3600_000L)
    }

    private val look = Runnable { poke() }

    /** Starts every reply whose time has come and plans the next one. Runs on the main thread. */
    fun poke(done: (() -> Unit)? = null) {
        app.main.removeCallbacks(look)
        val now = System.currentTimeMillis()
        val ready = ArrayList<Long>(); val firsts = HashSet<Long>()
        var next: Long? = null
        if (!app.visible && app.getSystemService(PowerManager::class.java).currentThermalStatus >= if (app.prefs.coolOnly) PowerManager.THERMAL_STATUS_MODERATE else PowerManager.THERMAL_STATUS_SEVERE) {
            // The phone is hot, and nobody is waiting at the screen. Look again in a while.
            ReplyJob.plan(app, now + 10 * 60_000); done?.invoke(); return
        }
        for (p in app.store.people()) {
            if (modelFor(p) == null) continue
            val waiting = app.store.waiting(p)
            if (waiting.isEmpty()) {
                val at = first(p, now) ?: continue
                if (at <= now) { ready += p.id; firsts += p.id } else next = minOf(next ?: at, at)
                continue
            }
            if (failed[p.id] == waiting.last().id) continue
            val at = due(p, waiting) ?: continue
            if (at <= now) ready += p.id else next = minOf(next ?: at, at)
        }
        if (ready.isNotEmpty() && !app.visible && Phone.playing(app)) { ReplyJob.plan(app, now + 10 * 60_000); app.main.postDelayed(look, 10 * 60_000); done?.invoke(); return }
        if (next != null) app.main.postDelayed(look, next - now)
        ReplyJob.plan(app, next)
        if (ready.isEmpty()) done?.invoke() else if (jobs == 0) round(ready, false, firsts, done) else done?.invoke()
    }

    /** Replies now, whatever the plan says. [force] skips the check for free memory. */
    fun reply(person: Long, force: Boolean = false) { failed.remove(person); round(listOf(person), force, emptySet(), null) }

    private fun round(people: List<Long>, force: Boolean, firsts: Set<Long>, done: (() -> Unit)?) {
        val now = ticket
        // Somebody is waiting for an answer, so the notebook can wait.
        stopLearning()
        jobs++
        worker.execute {
            mine = now
            try {
                if (!stopping && people.any { app.store.person(it)?.aware?.weather == true }) app.weather.refresh()
                val light = !app.visible && app.prefs.lightWhenClosed && app.downloads.ready(Models.qwen)
                // One load does all the waiting replies, and the model that is loaded already goes first.
                val all = people.mapNotNull { app.store.person(it) }.mapNotNull { p -> (if (light) Models.qwen else modelFor(p))?.let { p to it } }.sortedBy { (_, m) -> if (m == loaded) 0 else 1 }
                for ((m, group) in all.groupBy({ it.second }, { it.first })) for (p in group) {
                    if (stopping) break
                    writingAs = p.id
                    var first = p.id in firsts
                    if (load(m, force)) while (!stopping && write(p.id, m, first)) first = false
                    // Nobody waits for a text like this, so it isn't shown when it doesn't work.
                    if (first && state is BrainState.Problem && app.store.person(p.id)?.let { app.store.waiting(it).isEmpty() } == true) { firstFailed[p.id] = System.currentTimeMillis(); set(if (handle != 0L) BrainState.On else BrainState.Off) }
                    if (state is BrainState.Problem) app.store.person(p.id)?.let { q -> app.store.waiting(q).lastOrNull()?.let { failed[p.id] = it.id } }
                }
                if (state is BrainState.Problem) free() else set(if (handle != 0L) BrainState.On else BrainState.Off)
            } catch (e: Exception) {
                free(); firsts.forEach { firstFailed[it] = System.currentTimeMillis() }; people.forEach { id -> app.store.person(id)?.let { q -> app.store.waiting(q).lastOrNull()?.let { failed[id] = it.id } } }
                set(BrainState.Problem("Something went wrong while writing. Tap to try again"))
            } finally {
                writingAs = 0
                app.main.post { jobs--; done?.invoke(); settle(); if (jobs == 0) poke() }
            }
        }
    }

    /** Forgets what it knew about the chats, after a backup replaced them. */
    fun startFresh() { stop(); failed.clear(); worker.execute { startedFrom.clear() }; poke() }

    fun modelFor(p: Person) = Models.byId(p.model)?.takeIf { app.downloads.ready(it) } ?: model

    fun status(p: Person): Status {
        val s = state
        if (writingAs == p.id) return if (s is BrainState.Loading) Status("waking up… ${(s.done * 100).toInt()}%") else Status("typing…")
        val waiting = app.store.waiting(p)
        if (waiting.isEmpty()) return if (modelFor(p) == null) Status("needs a model") else Status(if (s is BrainState.On || s is BrainState.Writing || s is BrainState.Learning) "online" else "resting until you text")
        if (s is BrainState.Problem || failed[p.id] == waiting.last().id) return Status("can't reply right now")
        if (modelFor(p) == null) return Status("needs a model")
        val at = due(p, waiting) ?: return Status("will reply when you're here")
        if (at - System.currentTimeMillis() < 30_000) return Status(if (jobs > 0) "reading your text…" else "online")
        val day = java.time.Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault())
        val time = android.text.format.DateFormat.getTimeFormat(app).format(java.util.Date(at))
        return Status("will reply around " + (if (day.toLocalDate() == java.time.LocalDate.now()) time else "${day.dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.US)} $time"), true)
    }

    /** Stops the reply that is being written. The texts that are already sent stay. */
    fun stop() = synchronized(this) { ticket++; if (running != 0L) NativeEngine.cancel(running) }

    /** A copy in the app's own memory is faster, when Android's limit leaves room for it. */
    fun ownCopy(m: Model) = m.id !in app.prefs.tooBig && Limits.ownCopyFits(m.gigabytes, memory().totalMem / 1048576, android.os.Build.VERSION.SDK_INT)

    /** Set when Android closed the app last time because of its memory use, until it has been read. */
    @Volatile var closedFor: String? = null

    /** Android leaves a note when it closes an app for using too much memory. Then the model goes without its own copy from now on. */
    fun checkLastEnd() {
        val was = Models.byId(app.prefs.inMemory)
        app.prefs.inMemory = null
        val end = runCatching { app.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 1).firstOrNull() }.getOrNull() ?: return
        if (end.timestamp <= app.prefs.lastEnd) return
        app.prefs.lastEnd = end.timestamp
        val limit = end.reason == 17 || end.description?.contains("MemoryLimiter") == true
        if (was == null || !(limit || end.reason == android.app.ApplicationExitInfo.REASON_LOW_MEMORY)) return
        app.prefs.tooBig = app.prefs.tooBig + was.id
        closedFor = "Android closed the app last time because ${was.name} used a lot of memory. It uses less now." +
            if (was == Models.stheno) " If it happens again, turn on the lighter model for replies while the app is closed." else ""
    }

    private fun load(m: Model, force: Boolean): Boolean {
        if (loaded == m && handle != 0L) return true
        val switching = handle != 0L
        free()
        NativeEngine.problem?.let { set(BrainState.Problem(it)); return false }
        // Android can drop the parts of a model that is read from its file and read them again, so that needs less to be free.
        val needs = if (ownCopy(m)) m.needsFreeGb else m.needsFreeGb - 1
        fun short(i: ActivityManager.MemoryInfo) = i.lowMemory || i.availMem / 1e9 < needs
        var memory = memory()
        // The model from before was only just let go, and it takes a moment until that counts as free.
        var tries = if (force) 0 else if (switching) 12 else 4
        while (short(memory) && tries-- > 0 && !stopping) { Thread.sleep(300); memory = memory() }
        if (!force && short(memory)) {
            val other = if (m == Models.stheno && app.downloads.ready(Models.qwen)) " or switch to Qwen3.5 4B" else ""
            set(BrainState.Problem("Only %.1f GB of RAM is free, and %s needs about %.1f GB. Close some apps%s, or tap to try anyway".format(memory.availMem / 1e9, m.name, needs, other)))
            return false
        }
        set(BrainState.Loading(0f))
        val h = NativeEngine.create()
        var shown = 0f
        val problem = NativeEngine.load(h, m.file(app.downloads.folder).path.toByteArray(), m.context, threads(m), ownCopy(m), object : NativeEngine.Progress {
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
        NativeEngine.setThreads(h, threads(m), readThreads(m))
        handle = h; running = h; loaded = m
        app.prefs.inMemory = m.id
        return true
    }

    private fun free() {
        if (handle == 0L) return
        synchronized(this) { running = 0L }
        NativeEngine.destroy(handle)
        handle = 0L; loaded = null
        app.prefs.inMemory = null
    }

    /** Answers what is waiting, or with [first] starts by itself when nothing is. Returns true when more texts came in meanwhile that should be answered right away too. */
    private fun write(person: Long, m: Model, first: Boolean): Boolean {
        val p = app.store.person(person) ?: return false
        val stored = app.store.messages(person, 400)
        val open = stored.filter { it.fromMe && it.id > p.answered }
        val last = open.lastOrNull()
        if (last == null && !first) return false
        val byItself = last == null
        writingAs = person
        set(BrainState.Writing)
        val t = timing(p)
        val texts = stored.filter { it !in open } + open // new ones can sit between the texts of the reply they interrupted
        val byId = stored.associateBy { it.id }
        val notes = app.store.notes(person)
        val core = Notebook.core(notes)
        val system = Prompt.system(p.persona, t.most, core)
        val now = System.currentTimeMillis()
        val facts = Phone.facts(app, p)
        val notices = Around.fresh(app.store.notices(person), now, app.prefs.forgetNotices)
        val around = Around.words(p.name, facts, notices, now)
        val said = if (byItself) (facts + notices.filter { it.told == 0L }.map { "${it.title} ${it.text}" }).joinToString("\n") else open.joinToString("\n") { it.text }
        val found = Notebook.find(said, stored.filter { it !in open }.takeLast(4).joinToString("\n") { it.text }, notes - core.toSet(), 5)
        val reminder = listOf(around, Notebook.reminder(p.name, found, app.store.reactedTo(person, Notebook.LIKED, 2), app.store.reactedTo(person, Notebook.DISLIKED, 2), now, ZoneId.systemDefault()),
            if (byItself) Around.starter(p.name, java.time.ZonedDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("EEEE h:mm a", java.util.Locale.US)), now - (stored.lastOrNull()?.time ?: now), notices.any { it.now && it.told == 0L }) else "",
        ).filter { it.isNotEmpty() }.joinToString("\n\n")
        val from = texts.indexOfFirst { it.id >= (startedFrom[person] ?: 0) }.coerceAtLeast(0)
        // Notes depend on the text before, so they are worked out for the whole chat first.
        val lines = texts.map { Line(it.fromMe, it.text, it.time, byId[it.answers]?.text) }
        val most = if (p.long) LONG_TOKENS else REPLY_TOKENS
        fun turns(start: Int) = Prompt.turns(lines.drop(start), open.size.coerceAtMost(lines.size - start), p.knowsTime, t.gap, t.gaps, ZoneId.systemDefault())
        val start = Prompt.startThatFits(lines.map { Turn(it.fromMe, it.text) }, from, m.context - most - 16) { part ->
            NativeEngine.count(handle, Prompt.build(m.format, system, turns(lines.size - part.size), reminder).all.toByteArray())
        }
        startedFrom[person] = texts[start].id
        var started = false
        val reply = ReplySplitter(p.name, if (t.most == 1) 1 else if (p.long) 8 else 4) { text ->
            val id = app.store.add(person, false, text)
            if (byItself && !started) { started = true; app.store.markFirst(id) }
            if (!app.visible) notify(p, text, id)
            app.changed()
        }
        val problem = generate(m, Prompt.build(m.format, system, turns(start), reminder), most, p.creative, DoubleArray(6)) { !stopping && reply.add(it) }
        if (stopping) return false
        reply.finish()
        if (problem.isNotEmpty() || reply.sent == 0) {
            set(BrainState.Problem(if (problem.isNotEmpty()) "$problem. Tap to try again" else "${p.name} didn't know what to say. Tap to try again"))
            return false
        }
        if (last != null) app.store.answered(person, last.id)
        // Newer versions of these may have come in meanwhile, and those are still new.
        val told = notices.filter { it.told == 0L }.associateBy { it.id }
        if (told.isNotEmpty()) app.store.setNotices(person, app.store.notices(person).map { n -> if (told[n.id]?.time == n.time) n.copy(told = now) else n })
        val q = app.store.person(person) ?: return false
        return app.store.waiting(q).isNotEmpty() && timing(q).how == When.NOW
    }

    private fun generate(m: Model, prompt: Parts, most: Int, creative: Int, stats: DoubleArray, keep: Boolean = true, temp: Float? = null, onPiece: (ByteArray) -> Boolean): String {
        // The part about the character is kept on the phone once the model has read it.
        val file = java.io.File(states, java.security.MessageDigest.getInstance("SHA-256").digest((m.id + m.sha256 + m.context + prompt.system).toByteArray()).joinToString("") { "%02x".format(it) }.take(40))
        if (keep && file.exists()) file.setLastModified(System.currentTimeMillis())
        val e = NativeEngine.generate(handle, prompt.system.toByteArray(), prompt.chat.toByteArray(), prompt.tail.toByteArray(), (if (keep) file.path else "").toByteArray(),
            temp ?: (m.temp * floatArrayOf(0.75f, 1f, 1.15f)[creative]), m.topK, m.topP, m.minP, m.repeat, most,
            object : NativeEngine.Pieces { override fun onPiece(piece: ByteArray) = onPiece(piece) }, stats)
        states.listFiles()?.sortedByDescending { it.lastModified() }?.drop(12)?.forEach { it.delete() }
        return e
    }

    // ---- the notebook ----

    private fun charging() = app.getSystemService(BatteryManager::class.java).isCharging

    /** Characters with enough new texts to learn from. While the app is open it waits longer, because it makes the next reply slower. */
    private fun toLearn(): List<Person> {
        if (System.currentTimeMillis() < learnAgainAt) return emptyList()
        val least = if (app.visible) 40 else 6
        return app.store.people().filter { p -> p.learns && modelFor(p) != null && app.store.unlearned(p).let { t -> t.size >= least && t.count { it.fromMe } >= 2 } }
    }

    /** Learns from everything that is new, then calls [done]. A reply that is due goes first. */
    fun learn(people: List<Long>, done: (() -> Unit)? = null) {
        if (learnJobs > 0) { done?.invoke(); return }
        learnJobs++; stopLearning = false
        val now = ticket
        worker.execute {
            mine = now
            try {
                val all = people.mapNotNull { app.store.person(it) }.mapNotNull { p -> modelFor(p)?.let { p to it } }.sortedBy { (_, m) -> if (m == loaded) 0 else 1 }
                for ((p, m) in all) {
                    if (stopping || stopLearning) break
                    if (!load(m, false)) { learnAgainAt = System.currentTimeMillis() + 30 * 60_000L; break }
                    set(BrainState.Learning)
                    var rounds = 0
                    while (!stopping && !stopLearning && rounds++ < 5 && learnFrom(p.id, m)) Unit
                }
            } catch (e: Exception) { learnAgainAt = System.currentTimeMillis() + 30 * 60_000L } finally {
                set(if (handle != 0L) BrainState.On else BrainState.Off)
                app.main.post { learnJobs--; app.changed(); done?.invoke(); settle() }
            }
        }
    }

    /** Stops writing notes. The texts it was reading get read again next time. */
    fun stopLearning() = synchronized(this) { if (learnJobs > 0) { stopLearning = true; if (running != 0L) NativeEngine.cancel(running) } }

    /** For the job that runs while the phone charges. */
    fun learnWaiting(done: () -> Unit) { val new = toLearn(); if (new.isEmpty() || jobs > 0) done() else learn(new.map { it.id }, done) }

    /** Reads one part of the chat and writes notes about it. Returns true when there is more to read. */
    private fun learnFrom(id: Long, m: Model): Boolean {
        val p = app.store.person(id) ?: return false
        val new = app.store.unlearned(p)
        if (new.count { it.fromMe } == 0) return false
        val notes = app.store.notes(id)
        val system = Notebook.instructions(p.name)
        fun parts(chat: List<Message>): Parts {
            val said = chat.joinToString("\n") { it.text }
            return Prompt.build(m.format, system, listOf(Turn(true, Notebook.question(p.name, Notebook.find(said, "", notes, 10), chat.map { it to null }))))
        }
        var part = new.take(60)
        while (part.size > 2 && NativeEngine.count(handle, parts(part).all.toByteArray()) > m.context - NOTE_TOKENS - 16) part = part.take(part.size * 2 / 3)
        val out = java.io.ByteArrayOutputStream()
        val problem = generate(m, parts(part), NOTE_TOKENS, 1, DoubleArray(6), false, 0.2f) { !stopping && !stopLearning && out.write(it).let { true } }
        if (stopping || stopLearning) return false // nothing is marked as read, so it starts here again next time
        if (problem.isNotEmpty()) { learnAgainAt = System.currentTimeMillis() + 30 * 60_000L; return false }
        if (app.store.person(id) == null) return false
        for ((kind, text) in Notebook.read(out.toString("UTF-8"), part.joinToString("\n") { it.text })) app.store.remember(id, kind, text, true)
        app.store.learned(id, part.last().id)
        return part.size < new.size
    }

    /** One text from a character that isn't saved yet, so its voice can be heard first. */
    fun sample(who: Person, onDone: (String?) -> Unit) {
        val now = ticket
        jobs++
        worker.execute {
            mine = now
            val m = modelFor(who)
            var text: String? = null
            try {
                if (m != null && !stopping && load(m, false)) {
                    set(BrainState.Writing)
                    val s = ReplySplitter(who.name, 3) { text = if (text == null) it else "$text\n$it" }
                    val e = generate(m, Prompt.build(m.format, Prompt.system(who.persona, Timing.DECIDES), listOf(Turn(true, "hey! what are you up to tonight?"))), 160, who.creative, DoubleArray(6), false) { !stopping && s.add(it) }
                    if (!stopping && e.isEmpty()) s.finish()
                    set(BrainState.On)
                }
            } catch (e: Exception) { free(); set(BrainState.Off) } finally {
                app.main.post { jobs--; onDone(text); settle(); if (jobs == 0) poke() }
            }
        }
    }

    // ---- letting go of the memory ----

    /** The model is still in memory, so this is the cheapest moment to learn from the chat. Settling again unloads it afterwards. */
    private val unloadLater = Runnable {
        val new = toLearn()
        if (new.isNotEmpty() && (!saving() || charging())) learn(new.map { it.id }) { leftAlone = true } else unload()
    }
    private var leftAlone = false // the time after leaving has already passed
    private val watch = object : Runnable {
        override fun run() {
            if (state != BrainState.On) return
            if (memory().lowMemory) unload() else app.main.postDelayed(this, 15_000)
        }
    }

    /** Decides when to unload. Runs on the main thread whenever something changes. */
    fun settle() {
        app.main.removeCallbacks(unloadLater); app.main.removeCallbacks(watch)
        if (jobs == 0) poke()
        if (jobs > 0 || learnJobs > 0) return
        val saving = saving()
        // In power saver, learning waits for the charger. Without a loaded model it does too, so it never loads one just for this.
        val new = if (state is BrainState.Problem) emptyList() else toLearn()
        ReplyJob.learnLater(app, new.isNotEmpty())
        if (state != BrainState.On) return
        val learnNow = new.isNotEmpty() && (!saving || charging())
        if (learnNow && app.visible) return learn(new.map { it.id })
        app.main.postDelayed(watch, 15_000)
        fun unload() = if (learnNow) learn(new.map { it.id }) else this.unload()
        val how = if (saving) Unload.AFTER_REPLY else app.prefs.unload
        when {
            how == Unload.AFTER_REPLY -> unload()
            app.visible -> Unit
            how == Unload.WHILE_OPEN -> unload()
            leftAlone -> { leftAlone = false; unload() }
            else -> app.main.postDelayed(unloadLater, app.prefs.unloadMinutes * 60_000L)
        }
    }

    fun unload() { worker.execute { if (jobs == 0) { free(); set(BrainState.Off) } } }
    fun clearProblem() { if (state is BrainState.Problem) unload() }

    // ---- speed test ----

    fun test(m: Model, onStep: (String) -> Unit, onDone: (SpeedResult?, String?) -> Unit) {
        val now = ticket
        jobs++
        worker.execute {
            mine = now
            try { runTest(m, onStep, onDone) } finally { app.main.post { jobs--; settle() } }
        }
    }

    private fun runTest(m: Model, onStep: (String) -> Unit, onDone: (SpeedResult?, String?) -> Unit) {
            free()
            Thread.sleep(500)
            val before = ram(); val heat = heat()
            onStep("Loading ${m.name}…")
            val t = System.nanoTime()
            if (!load(m, true)) { val why = (state as? BrainState.Problem)?.why; return onDone(null, why ?: "Stopped") }
            val loadTime = (System.nanoTime() - t) / 1e9
            set(BrainState.Writing)
            val cores = Runtime.getRuntime().availableProcessors()
            val rows = ArrayList<SpeedRow>()
            var ramLoaded = 0.0
            val chat = (1..14).flatMap { listOf(Turn(true, "Tell me about day $it of the trip, and what you ate."), Turn(false, "Day $it was long but good. We walked by the lake and split a plate of fries.")) } + Turn(true, "Describe the whole trip again in one very long text.")
            val prompt = Prompt.build(m.format, Prompt.system(Persona("Sam", "Sam likes to travel and never writes short texts."), 0), chat)
            for (n in listOf(2, 4, 6, 8).filter { it <= cores }) {
                if (stopping) break
                onStep("Testing with $n processor cores…")
                NativeEngine.setThreads(handle, n, n); NativeEngine.forget(handle)
                val s = DoubleArray(6)
                val problem = generate(m, prompt, 48, 1, s, false) { !stopping }
                if (problem.isNotEmpty()) break
                ramLoaded = maxOf(ramLoaded, ram())
                rows += SpeedRow(n, (s[0] - s[1]) / (s[3] / 1000).coerceAtLeast(0.001), s[2] / (s[4] / 1000).coerceAtLeast(0.001))
            }
            val heatAfter = heat()
            free(); set(BrainState.Off)
            Thread.sleep(1000)
            val battery = app.getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            val thermal = app.getSystemService(PowerManager::class.java).currentThermalStatus
            onDone(SpeedResult(m.name, loadTime, before, ramLoaded, ram(), rows, heat, heatAfter, battery, thermal, ownCopy(m)), null)
    }

    private fun memory() = ActivityManager.MemoryInfo().also { app.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
    private fun ram() = Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }.totalPss / 1e6
    private fun heat() = (app.registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10f

    private fun notify(p: Person, text: String, id: Long) {
        val open = PendingIntent.getActivity(app, 100 + p.id.toInt(), ChatActivity.intent(app, p.id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val unread = app.store.messages(p.id, 8).filter { !it.fromMe && it.id > p.seen && it.id <= id }.map { it.text }
        val hide = app.prefs.lock
        val n = Notification.Builder(app, App.REPLIES).setSmallIcon(R.drawable.ic_chat).setContentTitle(p.name).setContentText(if (hide) "New text" else text)
            .setStyle(Notification.BigTextStyle().bigText(if (hide) "New text" else unread.joinToString("\n"))).setAutoCancel(true).setContentIntent(open).setColor(p.color)
            .setVisibility(Notification.VISIBILITY_PRIVATE).build()
        app.getSystemService(NotificationManager::class.java).notify(REPLY_NOTE + p.id.toInt(), n)
    }

    companion object { const val REPLY_TOKENS = 220; const val LONG_TOKENS = 500; const val NOTE_TOKENS = 260; const val REPLY_NOTE = 1000 }
}
