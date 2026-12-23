package app.vynl

import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

// A channel, album or playlist can never become a player queue entry.
data class Card(
    val title: String, val byline: String, val image: String, val target: String, val track: Song?,
    val kind: String = "", val artistId: String = "", val artistKind: String = "", val albumId: String = "",
    val popularity: String = "", val topResult: Boolean = false,
) {
    val art get() = track ?: Song("", title, byline, image)
    val artist get() = target.startsWith("UC")
    val playlist get() = track == null && (kind == "MUSIC_PAGE_TYPE_PLAYLIST" || target.startsWith("VL"))

    companion object {
        fun song(value: Song) = Card(value.title, value.artist, value.cover, "", value)
        fun parse(item: JSONObject): Card? {
            val title = item.optString("title")
            val byline = item.optString("artist")
            val image = item.optString("art")
            val id = item.optString("id")
            val target = item.optString("browseId")
            if (title.isBlank()) return null
            val card = when {
                id.matches(Regex("[a-zA-Z0-9_-]{11}")) -> song(Song(id, title, byline, image))
                target.matches(Regex("[a-zA-Z0-9_-]{3,256}")) -> Card(title, byline, image, target, null)
                else -> return null
            }
            val detailed = card.copy(
                kind = item.optString("kind"), artistId = item.optString("artistId"),
                artistKind = item.optString("artistKind"), albumId = item.optString("albumId"),
                popularity = item.optString("popularity"), topResult = item.optBoolean("topResult"),
            )
            return if (detailed.playlist) {
                detailed.copy(image = editorialMixCover(detailed.target.ifBlank { detailed.title }))
            } else detailed
        }
    }
}

const val LIKED_SONGS_ART = "vynl:mix:2"
private val EDITORIAL_MIXES = intArrayOf(0, 1, 3, 4, 5, 6, 7, 8)

internal fun editorialMixCover(seed: String): String {
    val index = EDITORIAL_MIXES[Math.floorMod(seed.hashCode(), EDITORIAL_MIXES.size)]
    return "vynl:mix:$index"
}

data class Chip(val title: String, val params: String, val selected: Boolean)
data class Shelf(val title: String, val entries: List<Card>, val carousel: Boolean = false, val rows: Int = 0) {
    val songs = entries.mapNotNull { it.track }
}

data class CatalogPage(
    val shelves: List<Shelf>,
    val chips: List<Chip> = emptyList(),
    val continuation: String = "",
    val signed: Boolean = false,
    val suggestions: List<String> = emptyList(),
    val library: Boolean = false
) {
    fun albumArt(cover: String): CatalogPage {
        if (cover.isEmpty()) return this
        return copy(shelves = shelves.map { shelf ->
            shelf.copy(entries = shelf.entries.map { item ->
                val track = item.track
                if (track != null && track.art.isBlank()) item.copy(image = cover, track = track.copy(art = cover)) else item
            })
        })
    }

    fun append(more: CatalogPage): CatalogPage {
        val combined = shelves.toMutableList()
        for (shelf in more.shelves) {
            val last = combined.lastOrNull()
            if (last != null && !last.carousel && !shelf.carousel && shelf.title.isEmpty()) {
                combined[combined.lastIndex] = last.copy(entries = last.entries + shelf.entries)
            } else combined.add(shelf)
        }
        return copy(shelves = combined, continuation = more.continuation.takeUnless { it == continuation }.orEmpty())
    }

    companion object {
        private fun JSONArray.objects() = List(length()) { getJSONObject(it) }

        fun parse(json: JSONObject, authorized: Boolean): CatalogPage {
            val shelves = json.getJSONArray("shelves").objects().mapNotNull {
                val entries = it.getJSONArray("items").objects().mapNotNull(Card::parse)
                if (entries.isEmpty()) null else Shelf(it.optString("title"), entries, it.optBoolean("carousel"), it.optInt("rows"))
            }
            val chips = json.getJSONArray("chips").objects().map { Chip(it.getString("title"), it.getString("params"), it.optBoolean("selected")) }
            val suggestions = json.getJSONArray("suggestions")
            return CatalogPage(shelves, chips, json.optString("continuation"), authorized && json.optBoolean("signed"),
                List(suggestions.length()) { suggestions.getString(it) })
        }

        fun tracks(songs: List<Song>) = CatalogPage(if (songs.isEmpty()) emptyList() else listOf(Shelf("", songs.map(Card::song))))
    }
}

internal fun youtubeLink(text: String): String? {
    if (!text.startsWith("https://")) return null
    val uri = Uri.parse(text)
    if (uri.host !in setOf("youtube.com", "www.youtube.com", "music.youtube.com", "youtu.be", "m.youtube.com")) return null
    val id = uri.lastPathSegment.orEmpty()
    val list = uri.getQueryParameter("list").orEmpty()
    return when {
        uri.path == "/playlist" && list.matches(Regex("[a-zA-Z0-9_-]{3,250}")) -> "collection:VL$list"
        uri.pathSegments.firstOrNull() in setOf("browse", "channel") && id.matches(Regex("[a-zA-Z0-9_-]{3,256}")) -> "collection:$id"
        uri.host == "youtu.be" || uri.getQueryParameter("v") != null -> "search:$text"
        else -> null
    }
}
