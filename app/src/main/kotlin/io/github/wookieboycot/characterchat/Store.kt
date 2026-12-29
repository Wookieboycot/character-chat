package io.github.wookieboycot.characterchat

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

data class Person(val id: Long, val name: String, val about: String, val opening: String)
data class Message(val id: Long, val person: Long, val fromMe: Boolean, val text: String, val time: Long)
data class NetEntry(val time: Long, val host: String, val why: String, val result: String)

/** Chats, characters and the internet log. It all stays in the app's private storage. */
class Store(private val context: Context) : SQLiteOpenHelper(context, "chats.db", null, 1) {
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
    }

    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) = error("No upgrade from $old to $new")

    fun person(id: Long): Person = readableDatabase.rawQuery("SELECT id, name, about, opening FROM person WHERE id = ?", arrayOf("$id")).use {
        it.moveToFirst(); Person(it.getLong(0), it.getString(1), it.getString(2), it.getString(3))
    }

    fun savePerson(p: Person) {
        writableDatabase.update("person", ContentValues().apply { put("name", p.name); put("about", p.about); put("opening", p.opening) }, "id = ?", arrayOf("${p.id}"))
    }

    fun messages(person: Long, most: Int = 2000): List<Message> = readableDatabase.rawQuery(
        "SELECT id, from_me, text, time FROM (SELECT * FROM message WHERE person = ? ORDER BY id DESC LIMIT $most) ORDER BY id", arrayOf("$person"),
    ).use { c -> buildList { while (c.moveToNext()) add(Message(c.getLong(0), person, c.getInt(1) == 1, c.getString(2), c.getLong(3))) } }

    fun add(person: Long, fromMe: Boolean, text: String, time: Long = System.currentTimeMillis()): Long =
        writableDatabase.insertOrThrow("message", null, ContentValues().apply { put("person", person); put("from_me", if (fromMe) 1 else 0); put("text", text); put("time", time) })

    fun edit(id: Long, text: String) { writableDatabase.update("message", ContentValues().apply { put("text", text) }, "id = ?", arrayOf("$id")) }
    fun delete(id: Long) { writableDatabase.delete("message", "id = ?", arrayOf("$id")) }
    fun deleteFrom(person: Long, id: Long) { writableDatabase.delete("message", "person = ? AND id >= ?", arrayOf("$person", "$id")) }

    fun clearChat(p: Person) {
        writableDatabase.delete("message", "person = ?", arrayOf("${p.id}"))
        if (p.opening.isNotBlank()) add(p.id, false, p.opening)
    }

    fun logNet(host: String, why: String, result: String) {
        writableDatabase.insert("net", null, ContentValues().apply { put("time", System.currentTimeMillis()); put("host", host); put("why", why); put("result", result) })
        writableDatabase.execSQL("DELETE FROM net WHERE id <= (SELECT MAX(id) FROM net) - 500")
    }

    fun netLog(): List<NetEntry> = readableDatabase.rawQuery("SELECT time, host, why, result FROM net ORDER BY id DESC", null).use { c ->
        buildList { while (c.moveToNext()) add(NetEntry(c.getLong(0), c.getString(1), c.getString(2), c.getString(3))) }
    }
    fun clearNetLog() { writableDatabase.delete("net", null, null) }
}
