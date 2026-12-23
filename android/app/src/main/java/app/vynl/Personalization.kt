package app.vynl

import app.vynl.Core.tr
import android.net.Uri
import org.json.JSONObject
import java.time.LocalDate
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

private fun artistKey(value: String) = value.removeSuffix(" - Topic").trim().lowercase(Locale.ROOT)

private fun releaseArtist(card: Card) = card.byline.split("\u2022", "\u00b7").map(String::trim)
    .filterNot { it.lowercase(Locale.ROOT) in setOf("album", "single", "ep") || it.matches(Regex("""\d{4}""")) }
    .lastOrNull().orEmpty()

private fun albumKey(value: String) = value.lowercase(Locale.ROOT)
    .replace(Regex("""\s*[-\u2013]\s*(single|ep)$"""), "").trim()

data class ListeningTaste(val history: List<Song>, val favorites: List<Song>, val counts: Map<String, Int>) {
    private val recent = history.mapIndexed { index, song -> song.id to (50 - index).coerceAtLeast(1) }.toMap()
    private val liked = favorites.map { it.id }.toSet()
    private val songs = (history + favorites).filterNot { it.local }.distinctBy { it.id }
    private fun score(song: Song) = (recent[song.id] ?: 0) + (if (song.id in liked) 55 else 0) +
        (counts[song.id] ?: 0).coerceIn(0, 20) * 4
    private val artists = songs.groupBy { artistKey(it.artist) }
        .filterKeys { it.isNotBlank() }
        .mapValues { (_, tracks) -> tracks.sumOf(::score) }

    val seeds = songs.sortedByDescending(::score).distinctBy { artistKey(it.artist) }.take(3)
    val rotation = songs.sortedByDescending(::score).take(12)
    val known = songs.map { it.id }.toSet()
    val preferredArtists = songs.sortedByDescending(::score).map { it.artist }.filter(String::isNotBlank)
        .distinctBy(::artistKey).take(5)

    fun relevance(card: Card): Int {
        val artist = artistKey(card.track?.artist ?: if (card.artist) card.title else releaseArtist(card))
        return (artists[artist] ?: 0) + (card.track?.let(::score) ?: 0)
    }
}

suspend fun relatedMusic(seeds: List<Song>): List<Shelf> = coroutineScope {
    seeds.map { seed ->
        async(Dispatchers.IO) {
            val songs = runCatching { Music.browse("radio:${seed.id}") }.getOrDefault(emptyList())
            Shelf(tr("radio-from") + " " + seed.title, songs.map(Card::song), carousel = true)
        }
    }.map { it.await() }
}

fun personalizeHome(base: CatalogPage, taste: ListeningTaste, radio: List<Shelf>): CatalogPage {
    if (taste.seeds.isEmpty()) return base
    val seen = taste.known.toMutableSet()
    val related = radio.mapNotNull { shelf ->
        val tracks = shelf.entries.filter { it.track?.id?.let(seen::add) == true }
            .sortedByDescending(taste::relevance).take(12)
        if (tracks.isEmpty()) null else shelf.copy(entries = tracks)
    }
    val ranked = base.shelves.map { shelf ->
        shelf.copy(entries = shelf.entries.sortedByDescending(taste::relevance))
    }.sortedByDescending { shelf -> shelf.entries.take(4).sumOf(taste::relevance) }
    val rotation = Shelf(tr("rotation"), taste.rotation.map(Card::song), carousel = true)
    return base.copy(shelves = listOf(rotation) + related + ranked)
}

internal fun releaseRanking(cards: List<Card>, taste: ListeningTaste, radio: List<Shelf>): List<Card> {
    val related = radio.flatMap { it.songs }.groupingBy { artistKey(it.artist) }.eachCount()
    return cards.distinctBy { it.target.ifBlank { it.track?.id ?: it.title } }
        .sortedByDescending { card ->
            val artist = artistKey(card.track?.artist ?: releaseArtist(card))
            taste.relevance(card) * 10 + (related[artist] ?: 0) * 8
        }
}

internal fun releaseArtists(taste: ListeningTaste, radio: List<Shelf>): List<String> {
    val direct = taste.preferredArtists.take(4)
    val adjacent = radio.flatMap { it.songs }.filter { it.artist.isNotBlank() }
        .groupBy { artistKey(it.artist) }.values.sortedByDescending { it.size }
        .map { it.first().artist }
    return (direct + adjacent).distinctBy(::artistKey).take(6)
}

private data class ReleaseMetadata(val title: String, val artist: String, val date: LocalDate)

private fun recentAlbums(artist: String): List<ReleaseMetadata> {
    val url = Uri.parse("https://itunes.apple.com/search").buildUpon()
        .appendQueryParameter("term", artist)
        .appendQueryParameter("entity", "album")
        .appendQueryParameter("attribute", "artistTerm")
        .appendQueryParameter("country", "US")
        .appendQueryParameter("limit", "60").build().toString()
    val results = JSONObject(String(Music.fetch(url, limit = 1_000_000))).getJSONArray("results")
    val today = LocalDate.now()
    return (0 until results.length()).mapNotNull { index ->
        val item = results.getJSONObject(index)
        val name = item.optString("artistName")
        val date = runCatching { LocalDate.parse(item.optString("releaseDate").take(10)) }.getOrNull()
        val title = item.optString("collectionName")
        if (artistKey(name) != artistKey(artist) || title.isBlank() || date == null ||
            date.isBefore(today.minusYears(1)) || date.isAfter(today)) null
        else ReleaseMetadata(title, name, date)
    }.distinctBy { albumKey(it.title) }.sortedByDescending { it.date }.take(2)
}

suspend fun personalizedReleases(artists: List<String>, token: String?): List<Card> = coroutineScope {
    val releases = artists.map { artist ->
        async(Dispatchers.IO) { runCatching { recentAlbums(artist) }.getOrDefault(emptyList()) }
    }.map { it.await() }
    val balanced = (0..1).flatMap { index -> releases.mapNotNull { it.getOrNull(index) } }.take(10)
    balanced.map { release ->
        async(Dispatchers.IO) {
            runCatching {
                val cards = Music.catalog("lookup:albums:${release.artist} ${albumKey(release.title)}", token)
                    .shelves.flatMap { it.entries }
                cards.firstOrNull {
                    it.track == null && !it.artist && albumKey(it.title) == albumKey(release.title) &&
                        artistKey(releaseArtist(it)) == artistKey(release.artist)
                }?.copy(byline = release.artist)
            }.getOrNull()
        }
    }.mapNotNull { it.await() }.distinctBy { it.target }
}
