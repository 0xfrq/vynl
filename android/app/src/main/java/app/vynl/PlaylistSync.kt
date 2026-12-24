package app.vynl

import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

data class Playlist(val id: String, val name: String)
data class Link(val youtube: Playlist, val spotify: Playlist) {
    override fun toString() = youtube.name + "  ↔  " + spotify.name
    fun json() = JSONObject().put("yt", youtube.id).put("ytName", youtube.name)
        .put("sp", spotify.id).put("spName", spotify.name)
    companion object {
        fun parse(row: JSONObject) = Link(Playlist(row.getString("yt"), row.getString("ytName")),
            Playlist(row.getString("sp"), row.getString("spName")))
    }
}

data class Suggestion(val link: Link, val toGoogle: Boolean, val source: Song, val match: Song?, val sure: Boolean) {
    val destination get() = if (toGoogle) link.youtube else link.spotify
}

private fun JSONArray.rows() = (0 until length()).mapNotNull { optJSONObject(it) }
private fun String.clean() = lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}]"), "")
private fun Song.artistKey() = artist.removeSuffix(" - Topic").clean()
private fun Song.titleKey() = title.replace(Regex("""(?i)\s*[(\[](official (music )?(video|audio)|lyrics?)[)\]]"""), "").clean()
private fun Song.key() = titleKey() + "/" + artistKey()

object Matching {
    fun plan(link: Link, toGoogle: Boolean, source: List<Song>, target: List<Song>,
             search: (Song) -> List<Song>): List<Suggestion> {
        val ids = target.mapTo(hashSetOf()) { it.id }
        val keys = target.mapTo(hashSetOf()) { it.key() }
        val suggestions = mutableListOf<Suggestion>()
        for (song in source.distinctBy { it.id }) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            if (song.key() in keys) continue
            val hits = search(song)
            val exact = hits.filter { it.key() == song.key() && song.artistKey().isNotEmpty() && song.titleKey().isNotEmpty() }
            val candidate = exact.firstOrNull() ?: hits.firstOrNull {
                it.titleKey() == song.titleKey() || (it.artistKey() == song.artistKey() &&
                    it.titleKey().contains(song.titleKey()))
            }
            if (candidate != null && (candidate.id in ids || candidate.key() in keys)) continue
            if (candidate != null) {
                ids.add(candidate.id)
                keys.add(candidate.key())
            }
            suggestions.add(Suggestion(link, toGoogle, song, candidate, exact.size == 1))
        }
        return suggestions
    }

    fun missing(existing: List<Song>, selected: List<Song>): List<Song> {
        val ids = existing.mapTo(hashSetOf()) { it.id }
        val keys = existing.mapTo(hashSetOf()) { it.key() }
        return selected.filter { ids.add(it.id) && keys.add(it.key()) }
    }
}

class PlaylistSync(private val accounts: Accounts) {
    private fun JSONObject.cover(): String {
        val thumbnails = optJSONObject("thumbnails") ?: return ""
        return listOf("maxres", "standard", "high", "medium", "default")
            .firstNotNullOfOrNull { thumbnails.optJSONObject(it)?.optString("url") }.orEmpty()
    }

    // Use the linked channel's own library when Music does not accept an Android grant.
    // Never substitute public songs for private playlists or likes.
    fun accountHome(): CatalogPage {
        val owner = accounts.googleName
        val lists = runCatching {
            googlePages("playlists?part=snippet&mine=true").map { item ->
                val meta = item.getJSONObject("snippet")
                Card(meta.getString("title"), owner, meta.cover(), "owned-" + item.getString("id"), null)
                    .withEditorialCover()
            }
        }
        val likes = runCatching {
            val recent = accounts.google("videos?part=snippet&myRating=like&maxResults=50")
            recent.getJSONArray("items").rows().mapNotNull { video ->
                val meta = video.getJSONObject("snippet")
                if (meta.optString("categoryId") != "10") return@mapNotNull null
                Card.song(Song(video.getString("id"), meta.getString("title"),
                    meta.optString("channelTitle").removeSuffix(" - Topic"), meta.cover()))
            }
        }
        if (lists.isFailure && likes.isFailure) throw requireNotNull(lists.exceptionOrNull())
        val tracks = likes.getOrNull().orEmpty()
        val playlists = lists.getOrNull().orEmpty()
        val shelves = mutableListOf<Shelf>()
        if (tracks.isNotEmpty()) shelves.add(Shelf(Core.tr("favorites"), tracks, true, 4))
        if (playlists.isNotEmpty()) shelves.add(Shelf(Core.tr("your-playlists"), playlists, true))
        android.util.Log.i("VynlCatalog", "Library playlists=${playlists.size}, music likes=${tracks.size}")
        return CatalogPage(shelves, library = true)
    }
    private fun googlePages(path: String): List<JSONObject> {
        val rows = mutableListOf<JSONObject>()
        val seen = mutableSetOf<String>()
        var token = ""
        do {
            check(seen.add(token))
            val page = accounts.google("$path&maxResults=50" + if (token.isEmpty()) "" else "&pageToken=" + Uri.encode(token))
            rows.addAll(page.getJSONArray("items").rows())
            token = page.optString("nextPageToken")
        } while (token.isNotEmpty())
        return rows
    }

    private fun spotifyPages(path: String): List<JSONObject> {
        val rows = mutableListOf<JSONObject>()
        var offset = 0
        while (true) {
            val page = accounts.spotify("$path?limit=50&offset=$offset")
            val items = page.getJSONArray("items")
            rows.addAll(items.rows())
            if (page.isNull("next")) return rows
            check(items.length() > 0)
            offset += items.length()
        }
    }

    fun googleLists() = googlePages("playlists?part=snippet&mine=true").map {
        Playlist(it.getString("id"), it.getJSONObject("snippet").getString("title"))
    }

    fun spotifyLists() = spotifyPages("me/playlists").filter {
        it.optBoolean("collaborative") || it.optJSONObject("owner")?.optString("id") == accounts.store.getString("spotifyId", "")
    }.map { Playlist(it.getString("id"), it.getString("name")) }

    fun youtubeTracks(list: Playlist) =
        googlePages("playlistItems?part=snippet&playlistId=" + Uri.encode(list.id)).mapNotNull {
            val data = it.getJSONObject("snippet")
            val id = data.getJSONObject("resourceId").optString("videoId")
            if (!id.matches(Regex("[a-zA-Z0-9_-]{11}")) || !data.has("videoOwnerChannelTitle")) null
            else Song(id, data.getString("title"), data.getString("videoOwnerChannelTitle").removeSuffix(" - Topic"),
                data.optJSONObject("thumbnails")?.optJSONObject("high")?.optString("url").orEmpty())
        }

    private fun spotifyTrack(data: JSONObject): Song? {
        if (data.optString("type") != "track" || data.optBoolean("is_local") || data.isNull("id")) return null
        val artist = data.optJSONArray("artists")?.optJSONObject(0)?.optString("name") ?: return null
        return Song(data.getString("id"), data.getString("name"), artist, "")
    }

    private fun spotifyTracks(list: Playlist) =
        spotifyPages("playlists/" + Uri.encode(list.id) + "/items").mapNotNull {
            (it.optJSONObject("item") ?: it.optJSONObject("track"))?.let(::spotifyTrack)
        }

    private fun searchSpotify(song: Song): List<Song> {
        val query = Uri.encode(song.title + " " + song.artist)
        return accounts.spotify("search?type=track&limit=5&q=$query")
            .getJSONObject("tracks").getJSONArray("items").rows().mapNotNull(::spotifyTrack)
    }

    fun review(link: Link): List<Suggestion> {
        val yt = youtubeTracks(link.youtube)
        val sp = spotifyTracks(link.spotify)
        return Matching.plan(link, true, sp, yt) { Music.browse("search:" + it.title + " " + it.artist) } +
            Matching.plan(link, false, yt, sp, ::searchSpotify)
    }

    // Re-read each destination after review, including when retrying a partial write.
    fun apply(selected: List<Suggestion>, added: (Int) -> Unit) {
        for ((key, pending) in selected.groupBy { it.toGoogle to it.destination }) {
            val (toGoogle, dest) = key
            val existing = if (toGoogle) youtubeTracks(dest) else spotifyTracks(dest)
            val tracks = Matching.missing(existing, pending.mapNotNull { it.match })
            if (toGoogle) {
                for (song in tracks) {
                    val video = JSONObject().put("kind", "youtube#video").put("videoId", song.id)
                    val snippet = JSONObject().put("playlistId", dest.id).put("resourceId", video)
                    accounts.google("playlistItems?part=snippet", JSONObject().put("snippet", snippet))
                    added(1)
                }
            } else {
                for (batch in tracks.chunked(100)) {
                    val uris = JSONArray(batch.map { "spotify:track:" + it.id })
                    accounts.spotify("playlists/" + Uri.encode(dest.id) + "/items", JSONObject().put("uris", uris))
                    added(batch.size)
                }
            }
        }
    }

    fun links(): List<Link> = JSONArray(accounts.store.getString(accounts.linkKey, "[]")!!)
        .rows().map(Link::parse)

    fun save(links: List<Link>) {
        accounts.store.edit().putString(accounts.linkKey, JSONArray(links.map { it.json() }).toString()).apply()
    }
}
