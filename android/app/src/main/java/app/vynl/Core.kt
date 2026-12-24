package app.vynl

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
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

data class Song(
    val id: String,
    val title: String,
    val artist: String,
    val art: String,
    val kind: String = "",
) {
    val local get() = id.startsWith("content://")
    val cover get() = art.ifBlank {
        if (!local && id.matches(Regex("[A-Za-z0-9_-]{11}"))) "https://i.ytimg.com/vi/$id/hqdefault.jpg" else ""
    }
    fun json(): JSONObject = JSONObject().put("id", id).put("title", title).put("artist", artist).put("art", art)
        .put("kind", kind)
    companion object {
        fun parse(obj: JSONObject) = Song(
            obj.getString("id"), obj.getString("title"), obj.optString("artist"), obj.optString("art"),
            obj.optString("kind"),
        )
        fun list(text: String): List<Song> {
            val array = JSONArray(text)
            return List(array.length()) { i -> parse(array.getJSONObject(i)) }
        }
    }
}

data class SavedAlbum(
    val target: String,
    val title: String,
    val artist: String,
    val image: String,
    val kind: String = "",
) {
    fun json(): JSONObject = JSONObject()
        .put("target", target).put("title", title).put("artist", artist).put("image", image).put("kind", kind)

    companion object {
        fun list(text: String): List<SavedAlbum> {
            val array = runCatching { JSONArray(text) }.getOrNull() ?: return emptyList()
            return (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val target = item.optString("target")
                val title = item.optString("title")
                if (target.isBlank() || title.isBlank()) null else SavedAlbum(
                    target, title, item.optString("artist"), item.optString("image"), item.optString("kind"),
                )
            }
        }
    }
}

data class FollowedArtist(val target: String, val title: String, val image: String) {
    fun json(): JSONObject = JSONObject().put("target", target).put("title", title).put("image", image)

    companion object {
        fun list(text: String): List<FollowedArtist> {
            val array = runCatching { JSONArray(text) }.getOrNull() ?: return emptyList()
            return (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val target = item.optString("target")
                val title = item.optString("title")
                if (target.isBlank() || title.isBlank()) null
                else FollowedArtist(target, title, item.optString("image"))
            }
        }
    }
}

private fun storedStrings(text: String): List<String> {
    val array = runCatching { JSONArray(text) }.getOrNull() ?: return emptyList()
    return (0 until array.length()).mapNotNull { index ->
        array.optString(index).takeIf { it.isNotBlank() }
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
        val counts = JSONObject(store.getString("play-counts", "{}") ?: "{}")
        counts.put(song.id, (counts.optInt(song.id).coerceIn(0, 10000) + 1))
        val recent = songs("history").map { it.id }.toSet() + songs("favorites").map { it.id }
        counts.keys().asSequence().toList().filterNot { it in recent }.forEach { counts.remove(it) }
        store.edit().putString("play-counts", counts.toString()).apply()
    }
    fun playCount(song: Song): Int = JSONObject(store.getString("play-counts", "{}") ?: "{}").optInt(song.id)

    fun toggle(song: Song) {
        val old = songs("favorites")
        if (old.any { it.id == song.id }) save("favorites", old.filterNot { it.id == song.id })
        else save("favorites", listOf(song) + old)
    }

    fun savedAlbums(): List<SavedAlbum> = SavedAlbum.list(store.getString("saved-albums", "[]") ?: "[]")

    fun isAlbumSaved(target: String): Boolean = savedAlbums().any { it.target == target }

    fun toggleAlbum(album: SavedAlbum): Boolean {
        val old = savedAlbums()
        val add = old.none { it.target == album.target }
        val next = if (add) listOf(album) + old else old.filterNot { it.target == album.target }
        val array = JSONArray()
        next.forEach { array.put(it.json()) }
        store.edit().putString("saved-albums", array.toString()).apply()
        return add
    }

    fun followedArtists(): List<FollowedArtist> =
        FollowedArtist.list(store.getString("followed-artists", "[]") ?: "[]")

    fun isArtistFollowed(target: String): Boolean = followedArtists().any { it.target == target }

    fun toggleArtist(artist: FollowedArtist): Boolean {
        val old = followedArtists()
        val add = old.none { it.target == artist.target }
        val next = if (add) listOf(artist) + old else old.filterNot { it.target == artist.target }
        val array = JSONArray()
        next.forEach { array.put(it.json()) }
        store.edit().putString("followed-artists", array.toString()).apply()
        return add
    }

    fun cachedGenres(seed: String): List<String> {
        if (seed.isBlank() || store.getString("genre-seed", "") != seed) return emptyList()
        return storedStrings(store.getString("genre-names", "[]") ?: "[]")
    }

    fun saveGenres(seed: String, names: List<String>) {
        val array = JSONArray()
        names.forEach { array.put(it) }
        store.edit().putString("genre-seed", seed).putString("genre-names", array.toString()).apply()
    }

    fun audioVersion(id: String): Song? {
        val versions = runCatching { JSONObject(store.getString("audio-versions", "{}") ?: "{}") }.getOrNull()
            ?: return null
        val item = versions.optJSONObject(id) ?: return null
        return runCatching { Song.parse(item) }.getOrNull()
    }

    fun saveAudioVersion(id: String, song: Song) {
        val versions = runCatching { JSONObject(store.getString("audio-versions", "{}") ?: "{}") }.getOrNull()
            ?: JSONObject()
        versions.put(id, song.json())
        store.edit().putString("audio-versions", versions.toString()).apply()
    }

    fun replaceSong(from: Song, to: Song) {
        if (from.id == to.id && from == to) return
        for (key in listOf("history", "favorites")) {
            val old = songs(key)
            if (old.none { it.id == from.id }) continue
            save(key, old.map { if (it.id == from.id) to else it }.distinctBy { it.id })
        }
        val counts = JSONObject(store.getString("play-counts", "{}") ?: "{}")
        if (counts.has(from.id)) {
            val count = (counts.optInt(from.id).coerceIn(0, 10000) + counts.optInt(to.id)).coerceAtMost(10000)
            counts.remove(from.id)
            counts.put(to.id, count)
            store.edit().putString("play-counts", counts.toString()).apply()
        }
    }
}

class HttpFailure(val status: Int) : IOException()

object Music {
    @Volatile private var config: String? = null
    @Volatile private var expires = 0L
    val io = Executors.newFixedThreadPool(2)
    val main = Handler(Looper.getMainLooper())

    fun fetch(url: String, request: JSONObject? = null, limit: Int = 4_000_000, agent: String? = null,
              account: String? = null, referer: String? = null, form: String? = null): ByteArray {
        val http = URL(url).openConnection() as HttpsURLConnection
        try {
            http.connectTimeout = 6500
            http.readTimeout = 10000
            if (account != null) {
                check(request != null && url in catalogUrls)
                http.instanceFollowRedirects = false
                http.setRequestProperty("Authorization", "Bearer $account")
                http.setRequestProperty("X-Goog-Request-Time", (System.currentTimeMillis() / 1000).toString())
            }
            if (agent != null) http.setRequestProperty("User-Agent", agent)
            if (referer != null) http.setRequestProperty("Referer", referer)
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
                for (key in headers.keys()) {
                    // X-Origin is used by the browser cookie flow. Android sends OAuth.
                    if (account != null && key != "User-Agent") continue
                    http.setRequestProperty(key, headers.getString(key))
                }
                http.outputStream.use { it.write(request.getJSONObject("body").toString().toByteArray()) }
            }
            if (form != null) {
                check(request == null && account == null)
                val bytes = form.toByteArray(Charsets.UTF_8)
                http.requestMethod = "POST"
                http.doOutput = true
                http.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                http.setFixedLengthStreamingMode(bytes.size)
                http.outputStream.use { it.write(bytes) }
            }
            if (http.responseCode !in 200..299) {
                if (account != null) {
                    val status = runCatching {
                        val input = http.errorStream ?: return@runCatching null
                        val buffer = CharArray(4096)
                        val text = input.bufferedReader().use { String(buffer, 0, it.read(buffer).coerceAtLeast(0)) }
                        JSONObject(text).getJSONObject("error").optString("status")
                    }.getOrNull()?.takeIf { it in setOf("INVALID_ARGUMENT", "UNAUTHENTICATED", "PERMISSION_DENIED", "FAILED_PRECONDITION") }
                    android.util.Log.i("VynlCatalog", "Catalog HTTP ${http.responseCode} ${status.orEmpty()}")
                }
                throw HttpFailure(http.responseCode)
            }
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
        val cfg = if (action.startsWith("play:") || action.startsWith("play-ios:")) {
            config?.takeIf { SystemClock.elapsedRealtime() < expires } ?: "{}"
        } else bootstrap()
        val req = JSONObject(Core.run("request", action, cfg))
        return String(fetch(req.getString("url"), req))
    }

    private val catalogUrls = setOf("browse", "search", "music/get_search_suggestions", "next")
        .flatMap { path -> listOf("https://music.youtube.com/youtubei/v1/$path?prettyPrint=false",
            "https://youtubei.googleapis.com/youtubei/v1/$path?alt=json") }.toSet()

    fun catalog(action: String, account: String? = null): CatalogPage {
        val request = JSONObject(Core.run("request", action, bootstrap()))
        val url = request.getString("url")
        check(url in catalogUrls)
        fun read(token: String?): CatalogPage {
            val endpoint = if (token == null) url else url.substringBefore('?')
                .replace("https://music.youtube.com/", "https://youtubei.googleapis.com/") + "?alt=json"
            val body = if (token == null) request else oauthRequest(request)
            val bytes = fetch(endpoint, body, limit = 8_000_000, account = token)
            val result = CatalogPage.parse(JSONObject(Core.run("sections", "", String(bytes))), token != null)
            if (token != null && action.startsWith("home:")) {
                android.util.Log.i("VynlCatalog", "OAuth home signed=${result.signed}, shelves=${result.shelves.size}")
            }
            return result
        }
        if (account != null && (action == "home:" || !guestCatalog)) {
            try {
                val response = read(account)
                if (action == "home:") guestCatalog = !response.signed
                if (response.shelves.isNotEmpty() || response.suggestions.isNotEmpty() || response.signed) return response
            } catch (error: HttpFailure) {
                if (error.status !in listOf(400, 401, 403)) throw error
                if (action == "home:") guestCatalog = true
            }
        }
        return read(null)
    }

    @Volatile private var guestCatalog = false

    private fun oauthRequest(guest: JSONObject): JSONObject {
        val request = JSONObject(guest.toString())
        val context = request.getJSONObject("body").getJSONObject("context")
        context.put("user", JSONObject())
        context.getJSONObject("client").apply {
            remove("visitorData")
            remove("originalUrl")
            remove("platform")
        }
        return request
    }

    fun browse(action: String): List<Song> {
        val link = Uri.parse(action.removePrefix("search:"))
        if (action.startsWith("search:") && link.scheme == "https" &&
            link.host in setOf("youtube.com", "www.youtube.com", "music.youtube.com", "m.youtube.com", "youtu.be")) {
            val id = if (link.host == "youtu.be") link.lastPathSegment else link.getQueryParameter("v")
            if (id != null && id.matches(Regex("[a-zA-Z0-9_-]{11}"))) {
                val info = JSONObject(playerResponse(id)).getJSONObject("videoDetails")
                return listOf(Song(id, info.getString("title"), info.optString("author"), "https://i.ytimg.com/vi/$id/hqdefault.jpg"))
            }
        }
        return Song.list(Core.run("catalog", "", response(action)))
    }

    fun playerResponse(id: String, ios: Boolean = false) =
        response((if (ios) "play-ios:" else "play:") + id)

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
                // visionOS declines Made for Kids songs, which iOS Producer still plays.
                val result = streamFrom(song, saver, ios = false)
                    ?: runCatching { streamFrom(song, saver, ios = true) }.getOrNull()
                future.complete(result)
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

    private fun streamFrom(song: Song, saver: Boolean, ios: Boolean): JSONObject? {
        val body = playerResponse(song.id, ios)
        val result = Core.run(
            if (ios) "android-stream-ios" else "android-stream",
            if (saver) "saver" else "auto",
            body,
        )
        if (result != "null") return JSONObject(result)
        val status = runCatching {
            val reason = JSONObject(body).optJSONObject("playabilityStatus")
            "${reason?.optString("status")}: ${reason?.optString("reason")}"
        }.getOrNull().orEmpty()
        android.util.Log.i("VynlPlay", "${song.id} ${if (ios) "iOS Producer" else "visionOS"}: $status")
        return null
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
