package io.github.wookieboycot.characterchat

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors

data class Update(val code: Long, val name: String, val sha256: String, val size: Long, val notes: List<String>) {
    companion object {
        /** Reads the small file that comes with every release. Anything unexpected is refused. */
        fun parse(text: String): Update {
            val j = JSONObject(text)
            val notes = j.optJSONArray("notes")
            return checked(j.getLong("versionCode"), j.getString("versionName"), j.getString("sha256").lowercase(), j.getLong("size"),
                (0 until (notes?.length() ?: 0)).map { notes!!.getString(it) })
        }

        fun checked(code: Long, name: String, sum: String, size: Long, notes: List<String>): Update {
            require(Regex("[0-9]{1,4}(\\.[0-9]{1,4}){1,3}").matches(name)) { "version" }
            require(Regex("[0-9a-f]{64}").matches(sum)) { "sha256" }
            require(size in 1..200_000_000) { "size" }
            return Update(code, name, sum, size, notes)
        }
    }
}

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data class Newest(val text: String) : UpdateState
    data class Found(val update: Update) : UpdateState
    data class Getting(val part: Float) : UpdateState
    data class Failed(val why: String) : UpdateState
}

/** Finds new versions on this app's own GitHub page. Nothing is downloaded or installed without a tap. */
class Updater(private val app: App) {
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "updates") }
    @Volatile var state: UpdateState = UpdateState.Idle
        private set
    private fun set(s: UpdateState) { state = s; app.changed() }

    val current: PackageInfo get() = app.packageManager.getPackageInfo(app.packageName, PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()))

    /** Once a day at most, when the app is opened. */
    fun checkQuietly() {
        val now = System.currentTimeMillis()
        if (!app.prefs.autoUpdate || app.prefs.offline || now - app.prefs.lastUpdateCheck in 0..DAY) return
        check(true)
    }

    fun check(quiet: Boolean = false) {
        if (state is UpdateState.Checking || state is UpdateState.Getting) return
        set(UpdateState.Checking)
        worker.execute {
            try {
                val c = app.net.open("$PAGE/releases/latest/download/update.json", "Check for a new version", Sites.UPDATES)
                app.prefs.lastUpdateCheck = System.currentTimeMillis()
                if (c.responseCode == 404) return@execute set(UpdateState.Newest("There are no published versions yet"))
                if (c.responseCode != 200) throw IOException("GitHub answered with error ${c.responseCode}")
                val u = Update.parse(c.inputStream.use { String(it.readNBytes(100_000)) })
                set(if (u.code > current.longVersionCode) UpdateState.Found(u) else UpdateState.Newest("You have the newest version"))
            } catch (e: Exception) { set(if (quiet) UpdateState.Idle else UpdateState.Failed(e.message ?: "Couldn't check for updates")) }
        }
    }

    fun install(u: Update) {
        if (state is UpdateState.Getting) return
        set(UpdateState.Getting(0f))
        worker.execute {
            val file = File(app.cacheDir, "update.apk")
            try {
                download(u, file)
                verify(u, file)
                handOver(file)
                set(UpdateState.Found(u))
            } catch (e: Exception) { set(UpdateState.Failed(e.message ?: "The update couldn't be installed")) } finally { file.delete() }
        }
    }

    private fun download(u: Update, file: File) {
        val c = app.net.open("$PAGE/releases/download/v${u.name}/character-chat.apk", "Download version ${u.name}", Sites.UPDATES)
        if (c.responseCode != 200) throw IOException("GitHub answered with error ${c.responseCode}")
        var done = 0L
        file.outputStream().use { out -> c.inputStream.use { input ->
            val buf = ByteArray(1 shl 16)
            while (true) {
                app.net.checkOnline()
                val n = input.read(buf); if (n < 0) break
                done += n
                if (done > u.size) throw IOException("The update is bigger than it should be, so it wasn't installed")
                out.write(buf, 0, n)
                if (done % 20 == 0L) set(UpdateState.Getting(done.toFloat() / u.size))
            }
        } }
    }

    private fun verify(u: Update, file: File) {
        if (Downloads.sha256(file) != u.sha256) throw IOException("The update didn't match its fingerprint, so it wasn't installed")
        val new = app.packageManager.getPackageArchiveInfo(file.path, PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()))
            ?: throw IOException("The update is damaged, so it wasn't installed")
        val now = current
        fun signers(p: PackageInfo) = p.signingInfo?.apkContentsSigners?.map { it.toCharsString() }?.toSet().orEmpty()
        refuse(new.packageName == app.packageName, u.code, new.longVersionCode, now.longVersionCode, signers(new), signers(now))?.let { throw IOException("$it, so it wasn't installed") }
    }

    private fun handOver(file: File) {
        val installer = app.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply { setAppPackageName(app.packageName) }
        installer.openSession(installer.createSession(params)).use { s ->
            s.openWrite("app", 0, file.length()).use { out -> file.inputStream().use { it.copyTo(out) }; s.fsync(out) }
            val back = PendingIntent.getBroadcast(app, 3, Intent(app, InstallReceiver::class.java).setPackage(app.packageName), PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            s.commit(back.intentSender)
        }
    }

    fun failed(why: String) = set(UpdateState.Failed(why))

    companion object {
        const val PAGE = "https://github.com/Wookieboycot/character-chat"
        /** Every tested build, newest first. */
        const val BUILDS = "$PAGE/actions/workflows/check.yml?query=branch%3Amain+is%3Asuccess"
        private const val DAY = 24 * 3600_000L

        /** Why a downloaded update can't be trusted, or null when it can. */
        fun refuse(sameApp: Boolean, promised: Long, new: Long, now: Long, newSigners: Set<String>, signers: Set<String>): String? = when {
            !sameApp -> "The update is for a different app"
            new != promised || new <= now -> "The update isn't newer than this version"
            newSigners.isEmpty() || newSigners != signers -> "The update was signed with a different key"
            else -> null
        }
    }
}

class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, i: Intent) {
        when (i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION ->
                i.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)?.let { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            PackageInstaller.STATUS_SUCCESS, PackageInstaller.STATUS_FAILURE_ABORTED -> Unit
            else -> context.app.updater.failed("Android didn't install the update: ${i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "no reason given"}")
        }
    }
}
