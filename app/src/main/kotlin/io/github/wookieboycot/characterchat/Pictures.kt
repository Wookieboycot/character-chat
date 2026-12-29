package io.github.wookieboycot.characterchat

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.util.LruCache
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.Executors

/** The app's own copies of pictures. Saving them again leaves out the place and camera details that photos carry. */
class Pictures(private val app: App) {
    val folder = File(app.filesDir, "pictures").apply { mkdirs() }
    private val cache = object : LruCache<String, Bitmap>(60_000_000) { override fun sizeOf(k: String, b: Bitmap) = b.byteCount }
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "pictures") }

    fun file(name: String) = File(folder, name)

    /** Copies a chosen picture, then calls [done] on the main thread with its new name, or null when it can't be read. */
    fun add(from: Uri, most: Int, done: (String?) -> Unit) = add({ ImageDecoder.createSource(app.contentResolver, from) }, most, done)
    fun add(from: ByteArray, most: Int, done: (String?) -> Unit) = add({ ImageDecoder.createSource(ByteBuffer.wrap(from)) }, most, done)

    private fun add(source: () -> ImageDecoder.Source, most: Int, done: (String?) -> Unit) {
        worker.execute {
            val name = runCatching {
                val b = ImageDecoder.decodeBitmap(source()) { d, info, _ ->
                    val big = maxOf(info.size.width, info.size.height)
                    if (big > most) d.setTargetSize((info.size.width.toLong() * most / big).toInt().coerceAtLeast(1), (info.size.height.toLong() * most / big).toInt().coerceAtLeast(1))
                    d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
                val n = "${java.util.UUID.randomUUID()}.webp"
                file(n).outputStream().use { check(b.compress(Bitmap.CompressFormat.WEBP_LOSSY, 88, it)) }
                n
            }.getOrNull()
            app.main.post { done(name) }
        }
    }

    /** Like [add], but keeps a moving picture moving. */
    fun addBackground(from: Uri, done: (String?) -> Unit) {
        worker.execute {
            val name = runCatching {
                val b = app.contentResolver.openInputStream(from)!!.use { it.readNBytes(MOVING + 1) }
                if (b.size > MOVING || ImageDecoder.decodeDrawable(ImageDecoder.createSource(ByteBuffer.wrap(b)), ::fit) !is AnimatedImageDrawable) null
                else "${java.util.UUID.randomUUID()}.anim".also { file(it).writeBytes(b) }
            }.getOrNull()
            app.main.post { if (name != null) done(name) else add(from, 2400, done) }
        }
    }
    private fun fit(d: ImageDecoder, info: ImageDecoder.ImageInfo, s: ImageDecoder.Source) {
        val big = maxOf(info.size.width, info.size.height)
        if (big > 1080) d.setTargetSize((info.size.width * 1080 / big).coerceAtLeast(1), (info.size.height * 1080 / big).coerceAtLeast(1))
    }

    /** A picture to draw, which may move. Every view needs its own. */
    fun drawable(name: String, done: (Drawable?) -> Unit) {
        if (!name.endsWith(".anim")) return load(name) { b -> done(b?.let { BitmapDrawable(app.resources, it).apply { isFilterBitmap = true } }) }
        worker.execute { val d = runCatching { ImageDecoder.decodeDrawable(ImageDecoder.createSource(file(name)), ::fit) }.getOrNull(); app.main.post { done(d) } }
    }

    fun ready(name: String): Bitmap? = cache.get(name)

    fun load(name: String, done: (Bitmap?) -> Unit) {
        if (name.isEmpty()) return done(null)
        cache.get(name)?.let { return done(it) }
        worker.execute {
            val b = runCatching { ImageDecoder.decodeBitmap(ImageDecoder.createSource(file(name))) { d, _, _ -> d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE } }.getOrNull()
            if (b != null) cache.put(name, b)
            app.main.post { done(b) }
        }
    }

    /** Deletes pictures that no character uses any more. */
    fun tidy() = worker.execute {
        val used = app.store.people().flatMap { listOf(it.face, it.background.file) + it.scenes.values.map { b -> b.file } + it.extra.map { b -> b.file } } + app.prefs.background.file
        val old = System.currentTimeMillis() - 24 * 3600_000L
        folder.listFiles()?.filter { it.name !in used && it.lastModified() < old }?.forEach { it.delete() }
    }

    companion object { private const val MOVING = 25_000_000; fun isName(n: String) = Regex("[0-9a-f-]{36}\\.(webp|anim)").matches(n) }
}
