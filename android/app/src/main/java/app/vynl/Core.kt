package app.vynl

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.CompletableFuture
import android.os.SystemClock
import javax.net.ssl.HttpsURLConnection

object Core {
    init { System.loadLibrary("vynl") }
    @JvmStatic external fun run(action: String, arg: String, body: String): String
    private val strings by lazy { JSONObject(run("strings", Locale.getDefault().language, "")) }
    fun tr(key: String): String = strings.getString(key)
}

data class Song(val id: String, val title: String, val artist: String, val art: String) {
    val local get() = id.startsWith("content://")
    fun json(): JSONObject = JSONObject().put("id", id).put("title", title).put("artist", artist).put("art", art)
    companion object {
        fun list(text: String): List<Song> {
            val array = JSONArray(text)
            return List(array.length()) { i ->
                val obj = array.getJSONObject(i)
                Song(obj.getString("id"), obj.getString("title"), obj.optString("artist"), obj.optString("art"))
            }
        }
    }
}

class Library(context: Context) {
    private val store = context.getSharedPreferences("library", Context.MODE_PRIVATE)
    var saver: Boolean
        get() = store.getBoolean("saver", false)
        set(value) { store.edit().putBoolean("saver", value).apply() }

    fun songs(key: String): List<Song> = Song.list(store.getString(key, null) ?: "[]")
    fun save(key: String, songs: List<Song>) {
        val data = JSONArray()
        songs.forEach { data.put(it.json()) }
        store.edit().putString(key, data.toString()).apply()
    }
    fun played(song: Song) {
        save("history", listOf(song) + songs("history").filterNot { it.id == song.id }.take(49))
    }
    fun toggle(song: Song) {
        val old = songs("favorites")
        if (old.any { it.id == song.id }) save("favorites", old.filterNot { it.id == song.id })
        else save("favorites", listOf(song) + old)
    }
}

class HttpFailure(val status: Int) : IOException()

object Music {
    @Volatile private var config: String? = null
    @Volatile private var expires = 0L
    val io = Executors.newFixedThreadPool(2)
    val main = Handler(Looper.getMainLooper())

    fun fetch(url: String, request: JSONObject? = null, limit: Int = 4_000_000, agent: String? = null): ByteArray {
        val http = URL(url).openConnection() as HttpsURLConnection
        try {
            http.connectTimeout = 6500
            http.readTimeout = 10000
            if (agent != null) http.setRequestProperty("User-Agent", agent)
            if (url == "https://music.youtube.com/") {
                val headers = JSONObject(Core.run("request", "home:", "{}")).getJSONObject("headers")
                http.setRequestProperty("User-Agent", headers.getString("User-Agent"))
            }
            if (url.startsWith("https://lrclib.net/")) {
                http.setRequestProperty("User-Agent", "Vynl/0.1.0 (https://github.com/0xfrq/vynl)")
            }
            if (request != null) {
                http.doOutput = true
                http.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                val headers = request.getJSONObject("headers")
                for (key in headers.keys()) http.setRequestProperty(key, headers.getString(key))
                http.outputStream.use { it.write(request.getJSONObject("body").toString().toByteArray()) }
            }
            if (http.responseCode !in 200..299) throw HttpFailure(http.responseCode)
            return http.inputStream.use { input ->
                val bytes = ByteArrayOutputStream()
                val block = ByteArray(16384)
                while (true) {
                    val n = input.read(block)
                    if (n < 0) break
                    if (bytes.size() + n > limit) throw IOException()
                    bytes.write(block, 0, n)
                }
                bytes.toByteArray()
            }
        } finally { http.disconnect() }
    }

    @Synchronized private fun bootstrap(): String {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now < expires) config?.let { return it }
        val cfg = runCatching {
            val html = String(fetch("https://music.youtube.com/", limit = 3_000_000))
            JSONObject(Core.run("bootstrap", "", html))
        }.getOrDefault(JSONObject())
        expires = now + if (cfg.has("version")) 21_600_000 else 60_000
        val locale = Locale.getDefault()
        return cfg.put("language", locale.language).put("region", locale.country).toString().also { config = it }
    }

    private fun response(action: String): String {
        // A direct audio request doesn't need the catalog HTML or QuickJS.
        val cfg = if (action.startsWith("play:")) {
            config?.takeIf { SystemClock.elapsedRealtime() < expires } ?: "{}"
        } else bootstrap()
        val req = JSONObject(Core.run("request", action, cfg))
        return String(fetch(req.getString("url"), req))
    }

    fun browse(action: String): List<Song> {
        val link = Uri.parse(action.removePrefix("search:"))
        if (action.startsWith("search:") && link.scheme == "https" &&
            link.host in setOf("youtube.com", "www.youtube.com", "music.youtube.com", "youtu.be")) {
            val id = if (link.host == "youtu.be") link.lastPathSegment else link.getQueryParameter("v")
            if (id != null && id.matches(Regex("[a-zA-Z0-9_-]{11}"))) {
                val info = JSONObject(playerResponse(id)).getJSONObject("videoDetails")
                return listOf(Song(id, info.getString("title"), info.optString("author"), "https://i.ytimg.com/vi/$id/hqdefault.jpg"))
            }
        }
        val songs = Song.list(Core.run("catalog", "", response(action)))
        // Some guest feeds contain only albums and playlists.
        if (songs.isEmpty() && action == "home:") return browse("search:Top hits")
        return songs
    }

    fun playerResponse(id: String) = response("play:" + id)

    private val requests = Executors.newFixedThreadPool(3)
    private data class Entry(val time: Long, val future: CompletableFuture<JSONObject?>)
    private val streams = linkedMapOf<Pair<String, Boolean>, Entry>()

    @Synchronized fun invalidate(song: Song, saver: Boolean, source: JSONObject?) {
        val key = song.id to saver
        val cached = streams[key]?.future ?: return
        if (!cached.isCompletedExceptionally && cached.getNow(null) === source) streams.remove(key)
    }

    // Keep signed URLs in memory only. A tap can join an in-flight lookahead.
    @Synchronized fun stream(song: Song, saver: Boolean, fresh: Boolean = false): CompletableFuture<JSONObject?> {
        val key = song.id to saver
        val now = SystemClock.elapsedRealtime()
        streams.entries.removeAll { now - it.value.time > 300_000 }
        if (!fresh) streams[key]?.let { return it.future }
        if (streams.size >= 16) streams.remove(streams.keys.first())
        val future = CompletableFuture<JSONObject?>()
        streams[key] = Entry(now, future)
        requests.execute {
            try {
                val result = Core.run("android-stream", if (saver) "saver" else "auto", playerResponse(song.id))
                future.complete(if (result == "null") null else JSONObject(result))
            } catch (error: Exception) {
                future.completeExceptionally(error)
            } finally {
                if (future.isCompletedExceptionally || future.getNow(null) == null) synchronized(this) {
                    if (streams[key]?.future === future) streams.remove(key)
                }
            }
        }
        return future
    }

    fun hls(stream: JSONObject, saver: Boolean): CompletableFuture<String?> =
        CompletableFuture.supplyAsync({
            val master = fetch(stream.getString("hls"), limit = 1_000_000, agent = stream.getString("ua"))
            audioRendition(String(master), saver, stream.optString("track"))
        }, requests)
}

fun audioRendition(master: String, saver: Boolean, track: String): String? {
    val rows = master.lineSequence().filter {
        it.startsWith("#EXT-X-MEDIA:") && "TYPE=AUDIO" in it && "URI=\"" in it
    }.toList()
    for (id in if (saver) listOf("233", "234") else listOf("234", "233")) {
        val group = rows.filter { "GROUP-ID=\"$id\"" in it }
        val row = group.firstOrNull { "YT-EXT-AUDIO-CONTENT-ID=\"$track\"" in it }
            ?: group.firstOrNull { "DEFAULT=YES" in it } ?: group.firstOrNull() ?: continue
        val uri = row.substringAfter("URI=\"").substringBefore('"')
        if (Regex("""https://[a-zA-Z0-9.-]+\.googlevideo\.com/\S+""").matches(uri)) return uri
    }
    return null
}

object Covers {
    private val pool = Executors.newFixedThreadPool(3)
    private val cache = object : LruCache<String, Bitmap>(9 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val pending = mutableMapOf<String, MutableList<(Bitmap?) -> Unit>>()

    fun show(view: ImageView, song: Song, large: Boolean = false, ready: (Bitmap) -> Unit = {}) {
        val url = if (large && song.art.startsWith("https://lh3.googleusercontent.com/")) {
            song.art.replace(Regex("""=w\d+-h\d+"""), "=w640-h640")
        } else song.art
        view.tag = url
        if (!url.startsWith("https://")) return
        if (large) cache.get(song.art)?.let {
            view.setImageBitmap(it)
            ready(it)
        }
        val render: (Bitmap?) -> Unit = { image ->
            if (image != null && view.tag == url) {
                view.setImageBitmap(image)
                ready(image)
            }
        }
        cache.get(url)?.let { render(it); return }
        pending[url]?.let { it.add(render); return }
        pending[url] = mutableListOf(render)
        pool.execute {
            val image = runCatching {
                val data = Music.fetch(url, limit = 1_500_000)
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(data, 0, data.size, opts)
                opts.inJustDecodeBounds = false
                opts.inPreferredConfig = Bitmap.Config.RGB_565
                val maxSize = if (large) 800 else 480
                while (maxOf(opts.outWidth, opts.outHeight) / opts.inSampleSize.coerceAtLeast(1) > maxSize) {
                    opts.inSampleSize = opts.inSampleSize.coerceAtLeast(1) * 2
                }
                BitmapFactory.decodeByteArray(data, 0, data.size, opts)
            }.getOrNull()
            Music.main.post {
                if (image != null) cache.put(url, image)
                pending.remove(url)?.forEach { it(image ?: cache.get(song.art)) }
            }
        }
    }
}
