
package app.vynl

import app.vynl.Core.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import java.text.Normalizer
import java.util.Locale

internal const val AUDIO_KIND = "MUSIC_VIDEO_TYPE_ATV"
private const val AUDIO = AUDIO_KIND
private const val VIDEO = "MUSIC_VIDEO_TYPE_OMV"
private const val OFFICIAL_SOURCE = "MUSIC_VIDEO_TYPE_OFFICIAL_SOURCE_MUSIC"
private const val ARTIST = "MUSIC_PAGE_TYPE_ARTIST"
private const val ALBUM = "MUSIC_PAGE_TYPE_ALBUM"
private const val PLAYLIST = "MUSIC_PAGE_TYPE_PLAYLIST"

private fun normalizedSearch(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFKD)
    .lowercase(Locale.ROOT).replace(Regex("""\p{M}+"""), "")
    .replace(Regex("""[^\p{L}\p{N}]+"""), " ").trim()

private fun Card.performer(): String {
    if (kind == ARTIST) return title
    if (track != null) return track.artist.removeSuffix(" - Topic")
    return byline.split("\u2022", "\u00b7").map(String::trim)
        .filterNot { it.lowercase(Locale.ROOT) in setOf("album", "single", "ep", "playlist", "artist") ||
            it.matches(Regex("""\d{4}""")) || it.contains("songs", ignoreCase = true) }
        .firstOrNull().orEmpty()
}

private fun samePerformer(card: Card, reference: Card): Boolean {
    val referenceId = if (reference.kind == ARTIST) reference.target else reference.artistId
    if (referenceId.isNotBlank() && card.artistId.isNotBlank() && referenceId == card.artistId) return true
    val name = normalizedSearch(reference.performer())
    return name.isNotBlank() && normalizedSearch(card.performer()) == name
}

private val derivative = Regex(
    """(?i)(?:\b(?:karaoke|fanmade|fan made|nightcore|slowed|sped up|speed up|8d audio|hardstyle|bass boosted|ai cover|covered by|lyric video|with lyrics|reaction|remake)\b|[\(\[][^)\]]*\b(?:cover|instrumental|tv mix|acoustic version|remix|live performance|live session|ambient version)\b|\b(?:guitar cover|piano cover|vocal cover|acoustic cover|unofficial|lyrics only)\b|\s[-–|]\s*(?:cover|lyrics|remix|instrumental)\b)"""
)

private fun Card.isDerivative(query: String): Boolean {
    val titleKey = normalizedSearch(title)
    return derivative.containsMatchIn(title) && titleKey != normalizedSearch(query) ||
        Regex("""(?i)\b(?:karaoke|cover band|tribute band|party tyme|instrumental covers)\b""").containsMatchIn(performer())
}

private fun Card.officialAudio(): Boolean = track != null && (kind == AUDIO || (kind.isBlank() && albumId.startsWith("MPRE")))
private fun Card.officialVideo(): Boolean = track != null && (kind == VIDEO || (kind == OFFICIAL_SOURCE && artistKind == ARTIST))
private fun Card.officialArtist(): Boolean = track == null && kind == ARTIST
private fun Card.officialAlbum(): Boolean = track == null && (kind == ALBUM || (kind.isBlank() && target.startsWith("MPRE")))
private fun Card.officialPlaylist(): Boolean = track == null && (kind == PLAYLIST || target.startsWith("VL")) &&
    byline.split("\u2022", "\u00b7").any { it.trim().equals("YouTube Music", true) }

private fun Card.plays(): Double {
    val match = Regex("""(?i)([\d,.]+)\s*([KMB])?\s+(?:plays?|views?)""").find(popularity) ?: return 0.0
    val number = match.groupValues[1].replace(",", "").toDoubleOrNull() ?: return 0.0
    val multiplier = when (match.groupValues[2].uppercase(Locale.ROOT)) {
        "K" -> 1_000.0
        "M" -> 1_000_000.0
        "B" -> 1_000_000_000.0
        else -> 1.0
    }
    return number * multiplier
}

private fun Card.exactSong(query: String): Boolean {
    val title = normalizedSearch(title)
    val artist = normalizedSearch(performer())
    return title == query || (artist.isNotBlank() && (query == "$title $artist" || query == "$artist $title"))
}

private fun Card.recordingTitle(reference: Card): String {
    var name = normalizedSearch(title)
    val artist = normalizedSearch(reference.performer())
    if (artist.isNotBlank()) name = name.removePrefix("$artist ").removeSuffix(" $artist")
    return name.removeSuffix(" official music video").removeSuffix(" official video").removeSuffix(" official audio")
}

private fun Card.searchScore(query: String): Int {
    val name = normalizedSearch(title)
    val artist = normalizedSearch(performer())
    val tokens = query.split(' ').filter(String::isNotBlank)
    return when {
        name == query -> 100
        artist == query -> 90
        "$artist $name" == query || "$name $artist" == query -> 100
        tokens.isNotEmpty() && tokens.all { it in "$name $artist" } -> 75
        name.contains(query) -> 60
        else -> 0
    }
}

internal data class SearchGroup(val type: String, val cards: List<Card>)

internal fun officialSearchGroups(query: String, filter: String, all: List<Card>, songs: List<Card>, filtered: List<Card> = emptyList()): List<SearchGroup> {
    val key = normalizedSearch(query)
    if (key.isEmpty()) return emptyList()
    val artistIntent = all.firstOrNull { it.officialArtist() && normalizedSearch(it.title) == key }
    val albumIntent = all.firstOrNull { it.topResult && it.officialAlbum() && normalizedSearch(it.title) == key }
    val eligibleAudio = (songs + all + filtered).filter { it.officialAudio() && !it.isDerivative(query) }
    val exactAudio = eligibleAudio.filter { it.exactSong(key) }
    // YouTube Music's top result identifies the recording the query means, even when a
    // licensed cover by another artist has more plays or the same track title.
    val topTrack = all.firstOrNull {
        it.topResult && it.track != null && (it.officialAudio() || it.officialVideo()) &&
            !it.isDerivative(query)
    }
    val anchor = when {
        artistIntent != null || albumIntent != null -> null
        topTrack != null -> topTrack
        else -> exactAudio.maxWithOrNull(compareBy<Card> { it.plays() }.thenBy { it.topResult })
    }
    val performer = artistIntent ?: albumIntent ?: anchor

    fun relevant(card: Card): Boolean {
        if (card.isDerivative(query)) return false
        if (performer != null && !samePerformer(card, performer)) return false
        if (anchor == null) return true
        return card.recordingTitle(anchor) == normalizedSearch(anchor.title)
    }

    val comparator = compareByDescending<Card> { it.searchScore(key) }
        .thenByDescending { it.plays() }.thenByDescending { it.topResult }
    fun tracks(cards: List<Card>) = cards.sortedWith(comparator).distinctBy {
        normalizedSearch(it.title) to normalizedSearch(it.performer())
    }.take(50)
    fun entities(cards: List<Card>) = cards.sortedWith(comparator).distinctBy { it.target }.take(24)
    val audio = tracks(eligibleAudio.filter(::relevant))
    val videoCandidates = (if (filter == "videos") filtered + all else all + filtered)
        .filter { it.officialVideo() && relevant(it) }
    val videos = tracks(videoCandidates)
    val albums = entities((all + filtered).filter { it.officialAlbum() && !it.isDerivative(query) &&
        (performer == null || samePerformer(it, performer)) })
    val artists = entities((all + filtered).filter { it.officialArtist() &&
        (performer == null || normalizedSearch(it.title) == normalizedSearch(performer.performer()) ||
            (performer.artistId.isNotBlank() && it.target == performer.artistId)) })
    val playlists = entities((all + filtered).filter { card ->
        card.officialPlaylist() && (filter == "playlists" || performer == null ||
            normalizedSearch(card.title).contains(normalizedSearch(performer.performer())) ||
            normalizedSearch(card.title).contains(key))
    })
    val groups = when (filter) {
        "songs" -> listOf(SearchGroup("songs", audio))
        "videos" -> listOf(SearchGroup("videos", videos))
        "albums" -> listOf(SearchGroup("albums", albums))
        "artists" -> listOf(SearchGroup("artists", artists))
        "playlists" -> listOf(SearchGroup("playlists", playlists))
        "all" -> {
            val audioTitles = audio.map { normalizedSearch(it.title) to normalizedSearch(it.performer()) }.toSet()
            val separateVideos = videos.filter { (normalizedSearch(it.title) to normalizedSearch(it.performer())) !in audioTitles }
            val order = when {
                artistIntent != null -> listOf(SearchGroup("artists", artists), SearchGroup("songs", audio), SearchGroup("albums", albums))
                albumIntent != null -> listOf(SearchGroup("albums", albums), SearchGroup("songs", audio), SearchGroup("artists", artists))
                else -> listOf(SearchGroup("songs", audio), SearchGroup("artists", artists), SearchGroup("albums", albums))
            }
            order + SearchGroup("videos", separateVideos) + SearchGroup("playlists", playlists)
        }
        else -> emptyList()
    }
    return groups.filter { it.cards.isNotEmpty() }
}

internal fun officialGenreCards(page: CatalogPage): List<Card> {
    val shelf = page.shelves.maxByOrNull { shelf -> shelf.entries.count { it.track != null } }
        ?: return emptyList()
    val seen = mutableSetOf<String>()
    return shelf.entries.filter { card ->
        val track = card.track
        track != null && (card.officialAudio() || card.officialVideo()) &&
            !card.isDerivative("") && seen.add(track.id)
    }.take(18)
}

class SearchCache {
    private val pages = LinkedHashMap<String, CatalogPage>(16, 0.75f, true)

    fun get(key: String): CatalogPage? = synchronized(pages) { pages[key] }

    fun put(key: String, page: CatalogPage) = synchronized(pages) {
        pages[key] = page
        while (pages.size > 16) pages.remove(pages.keys.first())
    }
}

suspend fun loadOfficialSearch(query: String, filter: String, token: String?, cache: SearchCache): CatalogPage = coroutineScope {
    fun fetch(type: String) = async(Dispatchers.IO) {
        runCatching {
            val key = "$type:$query"
            cache.get(key) ?: Music.catalog("lookup:$key", token).also { cache.put(key, it) }
        }.onFailure { error ->
            val reason = if (error is HttpFailure) "HTTP ${error.status}" else error.javaClass.simpleName
            android.util.Log.w("VynlSearch", "$type: $reason")
        }
    }
    val all = fetch("all")
    val songs = fetch("songs")
    val extra = if (filter !in setOf("all", "songs")) fetch(filter) else null
    val allResult = all.await()
    val songResult = songs.await()
    val filteredResult = extra?.await()
    if (allResult.isFailure && songResult.isFailure && filteredResult?.isSuccess != true) {
        throw allResult.exceptionOrNull() ?: IllegalStateException("Search failed")
    }
    fun cards(page: Result<CatalogPage>?): List<Card> = page?.getOrNull()?.shelves.orEmpty().flatMap { it.entries }
    val groups = officialSearchGroups(query, filter, cards(allResult), cards(songResult), cards(filteredResult))
    CatalogPage(groups.map { Shelf(tr(it.type), it.cards) })
}
