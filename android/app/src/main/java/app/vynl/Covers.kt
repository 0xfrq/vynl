package app.vynl

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import android.widget.ImageView
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

internal object CoverUrl {
    private val sized = Regex("""^(https://(?:lh\d+|yt\d+)\.(?:googleusercontent\.com|ggpht\.com)/[^?]+)=(?:w\d+-h\d+|s\d+)(-.*)?$""")
    private val video = Regex("""^(https://i\.ytimg\.com/vi/[A-Za-z0-9_-]{11}/)(?:default|mqdefault|hqdefault|sddefault)\.jpg$""")

    fun forSize(source: String, side: Int): String {
        if (source.contains('?')) return source
        sized.matchEntire(source)?.let {
            return it.groupValues[1] + "=w$side-h$side" + it.groupValues[2]
        }
        if (side >= 720) video.matchEntire(source)?.let { return it.groupValues[1] + "maxresdefault.jpg" }
        return source
    }
}

object Covers {
    private const val HD = 1080
    private val playback = Executors.newFixedThreadPool(2)
    private val browsing = Executors.newFixedThreadPool(3)
    private fun cache(mb: Int) = object : LruCache<String, Bitmap>(mb * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val full = cache(14)
    private val thumbnails = cache(8)
    // Request state and delivery are confined to the main thread.
    private val pending = mutableMapOf<Pair<String, Int>, MutableList<(Bitmap?) -> Unit>>()
    private val writes = AtomicInteger()

    fun prepare(context: Context, song: Song, saver: Boolean) {
        if (saver || !song.art.startsWith("https://")) return
        load(context.applicationContext, song.art, HD, true) {}
    }

    fun artwork(context: Context, source: String, side: Int, ready: (Bitmap?) -> Unit) {
        if (!source.startsWith("https://")) {
            ready(null)
            return
        }
        load(context.applicationContext, source, side, false, ready)
    }

    fun show(view: ImageView, song: Song, large: Boolean, ready: (Bitmap) -> Unit) {
        val source = song.art
        if (!source.startsWith("https://")) return
        view.tag = source
        val side = if (large) HD else if (view.width > 192) 384 else 160
        fun render(image: Bitmap?) {
            if (image != null && view.tag == source) {
                view.setImageBitmap(image)
                ready(image)
            }
        }
        full.get(CoverUrl.forSize(source, HD))?.let { render(it); return }
        if (large) render(thumbnails.get(CoverUrl.forSize(source, 384)) ?: thumbnails.get(CoverUrl.forSize(source, 160)))
        load(view.context.applicationContext, source, side, large, ::render)
    }

    private fun load(context: Context, source: String, side: Int, priority: Boolean, done: (Bitmap?) -> Unit) {
        val url = if (side == 0) source else CoverUrl.forSize(source, side)
        val cache = if (side == HD) full else thumbnails
        val key = url to side
        cache.get(url)?.let { done(it); return }
        pending[key]?.let { it.add(done); return }
        pending[key] = mutableListOf(done)
        val pool = if (priority) playback else browsing
        pool.execute {
            val image = runCatching { read(context, url, side) }.getOrNull()
            Music.main.post {
                if (image != null) cache.put(url, image)
                val callbacks = pending.remove(key).orEmpty()
                if (image == null && url != source) {
                    // Some videos have no max-resolution artwork.
                    load(context, source, 0, priority) { fallback -> callbacks.forEach { it(fallback) } }
                } else callbacks.forEach { it(image) }
            }
        }
    }

    private fun read(context: Context, url: String, side: Int): Bitmap? {
        val dir = File(context.cacheDir, "covers")
        val digest = MessageDigest.getInstance("SHA-256").digest(url.toByteArray())
        val file = File(dir, android.util.Base64.encodeToString(digest,
            android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING or android.util.Base64.URL_SAFE))
        if (file.isFile) runCatching {
            val bitmap = decode(file.readBytes(), side)
            if (bitmap != null) {
                file.setLastModified(System.currentTimeMillis())
                return bitmap
            }
            file.delete()
        }
        val bytes = Music.fetch(url, limit = 4_000_000)
        val image = decode(bytes, side) ?: return null
        runCatching {
            dir.mkdirs()
            val part = File.createTempFile("cover", ".tmp", dir)
            try {
                part.writeBytes(bytes)
                part.renameTo(file)
            } finally { part.delete() }
            if (writes.getAndIncrement() % 16 == 0) {
                var size = 0L
                for (item in dir.listFiles().orEmpty().sortedByDescending { it.lastModified() }) {
                    if (item.extension == "tmp") continue
                    size += item.length()
                    if (size > 48L * 1024 * 1024) item.delete()
                }
            }
        }
        return image
    }

    private fun decode(bytes: ByteArray, side: Int): Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
        opts.inJustDecodeBounds = false
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888
        opts.inSampleSize = 1
        val limit = if (side == 0) 1280 else side * 3 / 2
        while (maxOf(opts.outWidth, opts.outHeight) / opts.inSampleSize > limit) opts.inSampleSize *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }
}
