package io.github.wookieboycot.characterchat

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.security.MessageDigest

sealed interface DownloadState {
    data object None : DownloadState
    data class Running(val done: Long, val total: Long) : DownloadState
    data class Checking(val part: Float) : DownloadState
    data object Ready : DownloadState
    data class Failed(val why: String) : DownloadState
}

/** Downloads one model at a time, carries on after an interruption, and checks the fingerprint before a file can be used. */
class Downloads(private val app: App) {
    val folder = File(app.noBackupFilesDir, "models").apply { mkdirs() }
    private val states = java.util.concurrent.ConcurrentHashMap<String, DownloadState>()
    @Volatile var active: Model? = null
        private set
    @Volatile private var stop = false

    fun state(m: Model): DownloadState = states[m.id] ?: when {
        m.file(folder).exists() -> DownloadState.Ready
        else -> DownloadState.None
    }
    fun ready(m: Model) = m.file(folder).exists()
    fun partBytes(m: Model) = m.part(folder).length()
    fun cancel() { stop = true }

    fun delete(m: Model) {
        m.file(folder).delete(); m.part(folder).delete(); states.remove(m.id); app.changed()
    }

    /** Runs on DownloadService's thread. */
    fun run(m: Model) {
        active = m; stop = false
        try {
            download(m)
            states.remove(m.id)
            if (app.prefs.model == null || Models.byId(app.prefs.model)?.let { ready(it) } != true) app.prefs.model = m.id
        } catch (e: Exception) {
            states[m.id] = if (stop) DownloadState.None else DownloadState.Failed(e.message ?: "The download stopped")
            if (stop) states.remove(m.id)
        } finally { active = null; app.changed() }
    }

    private fun set(m: Model, s: DownloadState) { states[m.id] = s; app.changed() }

    private fun download(m: Model) {
        val part = m.part(folder)
        set(m, DownloadState.Running(part.length(), (m.gigabytes * 1e9).toLong()))
        val left = (m.gigabytes * 1e9).toLong() - part.length() + 500_000_000
        if (folder.usableSpace < left) throw IOException("Not enough storage. Free up ${"%.1f".format((left - folder.usableSpace) / 1e9)} GB and try again")
        var tries = 0
        while (true) {
            val before = part.length()
            try { fetch(m, part); break } catch (e: OfflineException) { throw e } catch (e: Fatal) { throw e } catch (e: IOException) {
                if (stop) throw e
                tries = if (part.length() > before) 0 else tries + 1
                if (tries >= 5) throw IOException("The connection keeps dropping. Your progress is saved, so you can carry on later")
                Thread.sleep(3000L * (tries + 1))
            }
        }
        val sum = sha256(part) { set(m, DownloadState.Checking(it)); if (stop) throw IOException("Stopped") }
        if (!sum.equals(m.sha256, ignoreCase = true)) { part.delete(); throw IOException("The file didn't match its fingerprint, so it was deleted. Please download it again") }
        if (!part.renameTo(m.file(folder))) throw IOException("The file couldn't be saved")
    }

    private class Fatal(why: String) : IOException(why)

    private fun fetch(m: Model, part: File) {
        val from = part.length()
        val c = app.net.open(m.url, "Download ${m.name}", Sites.MODELS, from)
        try {
            when (c.responseCode) {
                HttpURLConnection.HTTP_OK, HttpURLConnection.HTTP_PARTIAL -> Unit
                416 -> return // everything is already here; the fingerprint check decides
                404, 401, 403 -> throw Fatal("The model isn't available at its address any more (error ${c.responseCode})")
                else -> throw IOException("The site answered with error ${c.responseCode}")
            }
            val resumed = c.responseCode == HttpURLConnection.HTTP_PARTIAL
            var done = if (resumed) from else 0L
            val total = if (c.contentLengthLong > 0) done + c.contentLengthLong else (m.gigabytes * 1e9).toLong()
            if (total > m.gigabytes * 1.05e9) throw Fatal("The file is bigger than it should be, so the app didn't download it")
            var shown = 0L
            FileOutputStream(part, resumed).use { out ->
                c.inputStream.use { input ->
                    val buf = ByteArray(1 shl 18)
                    while (true) {
                        if (stop) throw IOException("Stopped")
                        app.net.checkOnline()
                        val n = input.read(buf)
                        if (n < 0) break
                        done += n
                        if (done > total) throw Fatal("The file is bigger than it should be")
                        out.write(buf, 0, n)
                        if (done - shown > 5_000_000) { shown = done; set(m, DownloadState.Running(done, total)) }
                    }
                }
            }
            if (done < total) throw IOException("The connection dropped")
        } finally { c.disconnect() }
    }

    companion object {
        fun sha256(f: File, progress: (Float) -> Unit = {}): String {
            val d = MessageDigest.getInstance("SHA-256")
            var done = 0L; var shown = 0L
            FileInputStream(f).use { s ->
                val buf = ByteArray(1 shl 20)
                while (true) {
                    val n = s.read(buf); if (n < 0) break
                    d.update(buf, 0, n); done += n
                    if (done - shown > 50_000_000) { shown = done; progress(done.toFloat() / f.length()) }
                }
            }
            return d.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
