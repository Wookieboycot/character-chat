package io.github.wookieboycot.characterchat

import android.app.Activity
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

object Backups {
    private const val MOST = 400_000_000L

    fun save(app: App, to: Uri, password: CharArray) {
        val copy = File(app.cacheDir, "backup.db").apply { delete() }
        try {
            app.store.writableDatabase.execSQL("VACUUM INTO ?", arrayOf(copy.path))
            // Notifications are other people's words and only live for a day, so they don't belong in a backup.
            SQLiteDatabase.openDatabase(copy.path, null, SQLiteDatabase.OPEN_READWRITE).use { it.execSQL("DELETE FROM notice"); it.execSQL("VACUUM") }
            val zip = ByteArrayOutputStream()
            ZipOutputStream(zip).use { z ->
                fun put(name: String, data: ByteArray) { z.putNextEntry(ZipEntry(name)); z.write(data); z.closeEntry() }
                put("settings.json", JSONObject(app.prefs.forBackup()).toString().toByteArray())
                put("chats.db", copy.readBytes())
                app.pictures.folder.listFiles()?.filter { Pictures.isName(it.name) }?.forEach { put("pictures/${it.name}", it.readBytes()) }
            }
            val locked = Locker.lock(zip.toByteArray(), password)
            (app.contentResolver.openOutputStream(to, "wt") ?: error("closed")).use { it.write(locked) }
        } finally { copy.delete() }
    }

    /** Nothing on the phone changes until the whole backup has been read and checked. */
    fun restore(app: App, from: Uri, password: CharArray) {
        val file = (app.contentResolver.openInputStream(from) ?: error("closed")).use { it.readNBytes(MOST.toInt() + 1) }
        require(file.size <= MOST) { "That file is too big to be a backup" }
        val data = Locker.open(file, password)
        val work = File(app.cacheDir, "restore").apply { deleteRecursively(); File(this, "pictures").mkdirs() }
        try {
            var settings = emptyMap<String, String>(); var left = MOST * 2
            ZipInputStream(ByteArrayInputStream(data)).use { z ->
                while (true) {
                    val e = z.nextEntry ?: break
                    val b = z.readNBytes(left.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()); left -= b.size
                    require(left > 0) { "The backup is damaged" }
                    val picture = e.name.removePrefix("pictures/")
                    when {
                        e.name == "settings.json" -> settings = JSONObject(String(b)).let { j -> j.keys().asSequence().associateWith { j.getString(it) } }
                        e.name == "chats.db" -> File(work, "chats.db").writeBytes(b)
                        e.name.startsWith("pictures/") && Pictures.isName(picture) -> File(work, "pictures/$picture").writeBytes(b)
                    }
                }
            }
            val db = File(work, "chats.db")
            require(db.exists()) { "The backup has no chats in it" }
            SQLiteDatabase.openDatabase(db.path, null, SQLiteDatabase.OPEN_READWRITE).use { d ->
                require(d.isDatabaseIntegrityOk) { "The backup is damaged" }
                require(d.version in 1..Store.VERSION) { "This backup is from a newer version of the app. Update the app first" }
                d.rawQuery("SELECT COUNT(*) FROM person JOIN message ON message.person = person.id", null).use { it.moveToFirst() }
                d.execSQL("DELETE FROM net")
            }
            app.brain.stop()
            synchronized(app.store) { // nothing can open the chats while they are swapped
                app.store.close()
                val real = app.getDatabasePath(Store.FILE)
                SQLiteDatabase.deleteDatabase(real)
                db.copyTo(real, true)
            }
            File(work, "pictures").listFiles()?.forEach { it.copyTo(app.pictures.file(it.name), true) }
            app.prefs.fromBackup(settings)
            app.main.post { app.prefs.applyDark(app) }
        } finally { work.deleteRecursively() }
    }

    /** Closes every screen, so that nothing from the old chats is left on one. */
    fun restart(a: Activity) {
        a.startActivity(Intent(a, InboxActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        a.app.brain.startFresh()
    }
}
