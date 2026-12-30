package io.github.wookieboycot.characterchat

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONObject

/** A picture behind the chat. The position is the middle of what shows, from 0 to 1. */
data class Background(val file: String = "", val zoom: Float = 1f, val x: Float = 0.5f, val y: Float = 0.5f, val dim: Int = 35, val blur: Int = 0) {
    fun save() = "$file;$zoom;$x;$y;$dim;$blur"
    companion object {
        fun load(t: String?): Background {
            val p = t?.split(';')?.takeIf { it.size == 6 && Pictures.isName(it[0]) } ?: return Background()
            fun f(i: Int, or: Float, r: ClosedFloatingPointRange<Float>) = p[i].toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(r) ?: or
            return Background(p[0], f(1, 1f, 1f..5f), f(2, 0.5f, 0f..1f), f(3, 0.5f, 0f..1f), p[4].toIntOrNull()?.coerceIn(0, 90) ?: 35, p[5].toIntOrNull()?.coerceIn(0, 40) ?: 0)
        }
    }
}

enum class Bubble(val label: String) { ROUND("Round"), SOFT("Soft"), SHARP("Sharp") }
enum class Lettering(val label: String, val family: String) { PLAIN("Plain", "sans-serif"), SERIF("Bookish", "serif"), TYPED("Typed", "monospace"), LOOSE("Handwritten", "casual") }

data class Person(
    val id: Long = 0, val name: String, val about: String = "", val opening: String = "", val story: String = "", val style: String = "", val long: Boolean = false,
    val creative: Int = 1, val color: Int = Colors.basic[0], val bubble: Bubble = Bubble.ROUND, val lettering: Lettering = Lettering.PLAIN,
    val face: String = "", val background: Background = Background(),
    val timing: Timing? = null, val saverTiming: Timing? = null, val quiet: Quiet? = null, val knowsTime: Boolean = false, val model: String = "",
    val pinned: Boolean = false, val answered: Long = 0, val seen: Long = 0, val learned: Long = 0, val learns: Boolean = true,
    val aware: Aware = Aware(), val birthday: String = "",
    val scenes: Map<Scene, Background> = emptyMap(), val extra: List<Background> = emptyList(), val glow: Boolean = true,
    val voice: String = "", val pitch: Int = 5, val speed: Int = 5, val reads: Boolean = false,
) {
    val persona get() = Persona(name, about, story, style, long)
    /** What goes in the "more" column. New settings can be added without changing the database. */
    fun more(): String = JSONObject().put("story", story).put("style", style).put("long", long).put("creative", creative).put("color", color).put("bubble", bubble.name)
        .put("lettering", lettering.name).put("face", face).put("background", background.save()).put("timing", timing?.save() ?: "").put("saverTiming", saverTiming?.save() ?: "")
        .put("quiet", quiet?.save() ?: "").put("knowsTime", knowsTime).put("model", model).put("learns", learns).put("aware", aware.save()).put("birthday", birthday)
        .put("scenes", Scenes.save(scenes)).put("extra", extra.joinToString("|") { it.save() }).put("glow", glow).put("voice", voice).put("pitch", pitch).put("speed", speed).put("reads", reads).toString()
}

data class Message(val id: Long, val person: Long, val fromMe: Boolean, val text: String, val time: Long, val reaction: String = "", val answers: Long = 0)
data class NetEntry(val time: Long, val host: String, val why: String, val result: String)
data class Chat(val person: Person, val last: Message?, val unread: Int)

/** Chats, characters and the internet log. It all stays in the app's private storage. */
class Store(private val context: Context) : SQLiteOpenHelper(context, FILE, null, VERSION) {
    override fun onConfigure(db: SQLiteDatabase) { db.setForeignKeyConstraintsEnabled(true) }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE person (id INTEGER PRIMARY KEY, name TEXT NOT NULL, about TEXT NOT NULL, opening TEXT NOT NULL)")
        db.execSQL("CREATE TABLE message (id INTEGER PRIMARY KEY AUTOINCREMENT, person INTEGER NOT NULL REFERENCES person(id) ON DELETE CASCADE, from_me INTEGER NOT NULL, text TEXT NOT NULL, time INTEGER NOT NULL)")
        db.execSQL("CREATE INDEX message_person ON message(person, id)")
        db.execSQL("CREATE TABLE net (id INTEGER PRIMARY KEY AUTOINCREMENT, time INTEGER NOT NULL, host TEXT NOT NULL, why TEXT NOT NULL, result TEXT NOT NULL)")
        val opening = "heyy, new number who dis"
        db.insertOrThrow("person", null, ContentValues().apply {
            put("id", 1); put("name", "Mia"); put("opening", opening)
            put("about", "Mia is 26 and works nights at a record store. She is warm, quick and a little sarcastic. She loves old horror movies, bad puns and late-night diner food. She asks questions back, remembers what she is told, and says so when she disagrees.")
        })
        db.insertOrThrow("message", null, ContentValues().apply { put("person", 1); put("from_me", 0); put("text", opening); put("time", System.currentTimeMillis()) })
        onUpgrade(db, 1, VERSION)
    }

    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
        // A copy from before the change, in case something goes wrong with it.
        runCatching { val f = context.getDatabasePath(FILE); if (f.length() > 0) f.copyTo(java.io.File(context.noBackupFilesDir, "chats-before-$new.db"), true) }
        if (old < 2) {
            db.execSQL("ALTER TABLE person ADD COLUMN pinned INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE person ADD COLUMN answered INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE person ADD COLUMN seen INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE person ADD COLUMN more TEXT NOT NULL DEFAULT '{}'")
            db.execSQL("ALTER TABLE message ADD COLUMN reaction TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE message ADD COLUMN answers INTEGER NOT NULL DEFAULT 0")
            db.execSQL("UPDATE person SET answered = COALESCE((SELECT MAX(id) FROM message WHERE person = person.id AND from_me = 0), 0), seen = COALESCE((SELECT MAX(id) FROM message WHERE person = person.id), 0)")
        }
        if (old < 3) {
            db.execSQL("CREATE TABLE note (id INTEGER PRIMARY KEY AUTOINCREMENT, person INTEGER NOT NULL REFERENCES person(id) ON DELETE CASCADE, kind TEXT NOT NULL, text TEXT NOT NULL, time INTEGER NOT NULL, pinned INTEGER NOT NULL DEFAULT 0, fresh INTEGER NOT NULL DEFAULT 0)")
            db.execSQL("CREATE INDEX note_person ON note(person)")
            db.execSQL("ALTER TABLE person ADD COLUMN learned INTEGER NOT NULL DEFAULT 0")
        }
        if (old < 4) {
            db.execSQL("CREATE TABLE notice (id INTEGER PRIMARY KEY AUTOINCREMENT, person INTEGER NOT NULL REFERENCES person(id) ON DELETE CASCADE, app TEXT NOT NULL, name TEXT NOT NULL, title TEXT NOT NULL, text TEXT NOT NULL, time INTEGER NOT NULL, count INTEGER NOT NULL, told INTEGER NOT NULL, now INTEGER NOT NULL)")
            db.execSQL("ALTER TABLE message ADD COLUMN first INTEGER NOT NULL DEFAULT 0")
        }
    }

    /** An update leaves a copy of the chats from before it. Only the newest one is kept, and only for a month. */
    fun tidyCopies() {
        val all = context.noBackupFilesDir.listFiles { f -> Regex("chats-before-\\d+\\.db").matches(f.name) }?.sortedByDescending { it.lastModified() } ?: return
        all.forEachIndexed { i, f -> if (i > 0 || System.currentTimeMillis() - f.lastModified() > 30 * Around.DAY) f.delete() }
    }

    // ---- waiting notifications ----

    fun notices(person: Long): List<Notice> = readableDatabase.rawQuery("SELECT id, app, name, title, text, time, count, told, now FROM notice WHERE person = ? ORDER BY time", arrayOf("$person")).use { c ->
        buildList { while (c.moveToNext()) add(Notice(c.getLong(0), person, c.getString(1), c.getString(2), c.getString(3), c.getString(4), c.getLong(5), c.getInt(6), c.getLong(7), c.getInt(8) == 1)) }
    }
    fun setNotices(person: Long, all: List<Notice>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("notice", "person = ?", arrayOf("$person"))
            for (n in all) db.insertOrThrow("notice", null, ContentValues().apply {
                if (n.id > 0) put("id", n.id); put("person", person); put("app", n.app); put("name", n.name); put("title", n.title); put("text", n.text); put("time", n.time); put("count", n.count); put("told", n.told); put("now", if (n.now) 1 else 0)
            })
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    /** Marks a text as one that started by itself. */
    fun markFirst(id: Long) { writableDatabase.execSQL("UPDATE message SET first = 1 WHERE id = ?", arrayOf<Any>(id)) }
    /** When this character texted first, newest first, since [since]. */
    fun firsts(person: Long, since: Long): List<Long> = readableDatabase.rawQuery("SELECT time FROM message WHERE person = ? AND first = 1 AND time >= ? ORDER BY id DESC", arrayOf("$person", "$since")).use { c -> buildList { while (c.moveToNext()) add(c.getLong(0)) } }
    /** How many times in a row it texted first without an answer. */
    fun unanswered(person: Long): Int = readableDatabase.rawQuery("SELECT COUNT(*) FROM message WHERE person = ?1 AND first = 1 AND id > COALESCE((SELECT MAX(id) FROM message WHERE person = ?1 AND from_me = 1), 0)", arrayOf("$person")).use { it.moveToFirst(); it.getInt(0) }

    // ---- the notebook ----

    private fun Cursor.note() = Note(getLong(0), getLong(1), Kind.entries.firstOrNull { it.name == getString(2) } ?: Kind.FACT, getString(3), getLong(4), getInt(5) == 1, getInt(6) == 1)
    fun notes(person: Long): List<Note> = readableDatabase.rawQuery("SELECT id, person, kind, text, time, pinned, fresh FROM note WHERE person = ? ORDER BY id", arrayOf("$person")).use { c -> buildList { while (c.moveToNext()) add(c.note()) } }

    /** Adds a note, unless it is already there. Saying something again makes the old note count as new. Returns whether it was added. */
    fun remember(person: Long, kind: Kind, text: String, fresh: Boolean): Boolean {
        val old = notes(person).firstOrNull { it.kind == kind && Notebook.same(it.text, text) }
        if (old != null) { writableDatabase.execSQL("UPDATE note SET time = ? WHERE id = ?", arrayOf<Any>(System.currentTimeMillis(), old.id)); return false }
        writableDatabase.insertOrThrow("note", null, ContentValues().apply { put("person", person); put("kind", kind.name); put("text", text); put("time", System.currentTimeMillis()); put("fresh", if (fresh) 1 else 0) })
        // Very old notes that nobody pinned make room, so that a notebook never grows without end.
        writableDatabase.execSQL("DELETE FROM note WHERE person = ? AND pinned = 0 AND id NOT IN (SELECT id FROM note WHERE person = ? ORDER BY pinned DESC, time DESC LIMIT 600)", arrayOf<Any>(person, person))
        return true
    }
    fun change(n: Note) { writableDatabase.update("note", ContentValues().apply { put("kind", n.kind.name); put("text", n.text); put("pinned", if (n.pinned) 1 else 0) }, "id = ?", arrayOf("${n.id}")) }
    fun forget(id: Long) { writableDatabase.delete("note", "id = ?", arrayOf("$id")) }
    fun forgetAll(person: Long) { writableDatabase.delete("note", "person = ?", arrayOf("$person")) }
    fun notFresh(person: Long) { writableDatabase.execSQL("UPDATE note SET fresh = 0 WHERE person = ? AND fresh = 1", arrayOf<Any>(person)) }
    fun learned(person: Long, upTo: Long) { writableDatabase.execSQL("UPDATE person SET learned = ? WHERE id = ?", arrayOf<Any>(upTo, person)) }

    /** The texts that nothing has been learned from yet, oldest first. */
    fun unlearned(p: Person): List<Message> = messages(p.id).filter { it.id > p.learned }

    /** The newest texts from a character that got one of these reactions. */
    fun reactedTo(person: Long, with: Set<String>, most: Int): List<String> = readableDatabase.rawQuery(
        "SELECT text FROM message WHERE person = ? AND from_me = 0 AND reaction IN (${with.joinToString(",") { "?" }}) ORDER BY id DESC LIMIT $most", arrayOf("$person") + with,
    ).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }

    private fun Cursor.person(): Person {
        val j = runCatching { JSONObject(getString(7)) }.getOrDefault(JSONObject())
        fun name(k: String) = j.optString(k).takeIf(Pictures::isName) ?: ""
        return Person(
            getLong(0), getString(1), getString(2), getString(3), j.optString("story"), j.optString("style"), j.optBoolean("long"), j.optInt("creative", 1).coerceIn(0, 2),
            Colors.readable(j.optInt("color", Colors.basic[0])), Bubble.entries.firstOrNull { it.name == j.optString("bubble") } ?: Bubble.ROUND,
            Lettering.entries.firstOrNull { it.name == j.optString("lettering") } ?: Lettering.PLAIN, name("face"), Background.load(j.optString("background")),
            Timing.load(j.optString("timing")), Timing.load(j.optString("saverTiming")), Quiet.load(j.optString("quiet")), j.optBoolean("knowsTime"), j.optString("model"),
            getInt(4) == 1, getLong(5), getLong(6), getLong(8), j.optBoolean("learns", true),
            Aware.load(j.optString("aware")), j.optString("birthday").takeIf { Regex("([1-9]|1[0-2])-([1-9]|[12]\\d|3[01])").matches(it) } ?: "",
            Scenes.load(j.optString("scenes")), Scenes.loadList(j.optString("extra")), j.optBoolean("glow", true),
            j.optString("voice"), j.optInt("pitch", 5).coerceIn(0, 10), j.optInt("speed", 5).coerceIn(0, 10), j.optBoolean("reads"),
        )
    }

    fun people(): List<Person> = readableDatabase.rawQuery("SELECT $PERSON FROM person ORDER BY id", null).use { c -> buildList { while (c.moveToNext()) add(c.person()) } }
    fun person(id: Long): Person? = readableDatabase.rawQuery("SELECT $PERSON FROM person WHERE id = ?", arrayOf("$id")).use { if (it.moveToFirst()) it.person() else null }

    private fun values(p: Person) = ContentValues().apply { put("name", p.name); put("about", p.about); put("opening", p.opening); put("more", p.more()); put("pinned", if (p.pinned) 1 else 0) }

    /** Saves the character itself. How far the chat is answered and read is kept apart, because a reply can arrive meanwhile. */
    fun save(p: Person) { writableDatabase.update("person", values(p), "id = ?", arrayOf("${p.id}")) }

    fun create(p: Person): Long {
        val id = writableDatabase.insertOrThrow("person", null, values(p))
        if (p.opening.isNotBlank()) add(id, false, p.opening)
        seen(id)
        return id
    }
    fun remove(id: Long) { writableDatabase.delete("person", "id = ?", arrayOf("$id")) }

    fun answered(person: Long, upTo: Long) { writableDatabase.execSQL("UPDATE person SET answered = ? WHERE id = ?", arrayOf<Any>(upTo, person)) }
    fun seen(person: Long) { writableDatabase.execSQL("UPDATE person SET seen = COALESCE((SELECT MAX(id) FROM message WHERE person = person.id), 0) WHERE id = ?", arrayOf<Any>(person)) }

    fun inbox(): List<Chat> = people().map { p ->
        val unread = readableDatabase.rawQuery("SELECT COUNT(*) FROM message WHERE person = ? AND from_me = 0 AND id > ?", arrayOf("${p.id}", "${p.seen}")).use { it.moveToFirst(); it.getInt(0) }
        Chat(p, messages(p.id, 1).lastOrNull(), unread)
    }.sortedWith(compareByDescending<Chat> { it.person.pinned }.thenByDescending { it.last?.time ?: 0 })

    fun messages(person: Long, most: Int = 2000): List<Message> = readableDatabase.rawQuery(
        "SELECT id, from_me, text, time, reaction, answers FROM (SELECT * FROM message WHERE person = ? ORDER BY id DESC LIMIT $most) ORDER BY id", arrayOf("$person"),
    ).use { c -> buildList { while (c.moveToNext()) add(Message(c.getLong(0), person, c.getInt(1) == 1, c.getString(2), c.getLong(3), c.getString(4), c.getLong(5))) } }

    /** The texts that still need an answer. */
    fun waiting(p: Person): List<Message> = messages(p.id, 200).filter { it.fromMe && it.id > p.answered }

    fun add(person: Long, fromMe: Boolean, text: String, answers: Long = 0): Long = writableDatabase.insertOrThrow("message", null, ContentValues().apply {
        put("person", person); put("from_me", if (fromMe) 1 else 0); put("text", text); put("time", System.currentTimeMillis()); put("answers", answers)
    })

    fun edit(id: Long, text: String) { writableDatabase.update("message", ContentValues().apply { put("text", text) }, "id = ?", arrayOf("$id")) }
    fun react(id: Long, with: String) { writableDatabase.update("message", ContentValues().apply { put("reaction", with) }, "id = ?", arrayOf("$id")) }
    fun delete(id: Long) { writableDatabase.delete("message", "id = ?", arrayOf("$id")) }
    fun deleteFrom(person: Long, id: Long) { writableDatabase.delete("message", "person = ? AND id >= ?", arrayOf("$person", "$id")) }

    fun clearChat(p: Person) {
        writableDatabase.delete("message", "person = ?", arrayOf("${p.id}"))
        if (p.opening.isNotBlank()) add(p.id, false, p.opening)
        seen(p.id)
    }

    fun logNet(host: String, why: String, result: String) {
        writableDatabase.insert("net", null, ContentValues().apply { put("time", System.currentTimeMillis()); put("host", host); put("why", why); put("result", result) })
        writableDatabase.execSQL("DELETE FROM net WHERE id <= (SELECT MAX(id) FROM net) - 500")
    }

    fun netLog(): List<NetEntry> = readableDatabase.rawQuery("SELECT time, host, why, result FROM net ORDER BY id DESC", null).use { c ->
        buildList { while (c.moveToNext()) add(NetEntry(c.getLong(0), c.getString(1), c.getString(2), c.getString(3))) }
    }
    fun clearNetLog() { writableDatabase.delete("net", null, null) }

    companion object {
        const val FILE = "chats.db"; const val VERSION = 4
        private const val PERSON = "id, name, about, opening, pinned, answered, seen, more, learned"
    }
}
