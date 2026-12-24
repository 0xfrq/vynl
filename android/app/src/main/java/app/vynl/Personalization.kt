package app.vynl

import app.vynl.Core.tr
import android.net.Uri
import org.json.JSONObject
import java.time.LocalDate
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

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

internal fun newReleaseArtists(
    taste: ListeningTaste,
    followed: List<FollowedArtist>,
    saved: List<SavedAlbum>,
): List<String> = (taste.preferredArtists + followed.map { it.title } + saved.map { it.artist })
    .filter { it.isNotBlank() }
    .distinctBy(::artistKey)
    .take(8)

private val ITUNES_TO_YTM = mapOf(
    "Pop" to "Pop",
    "Hip-Hop/Rap" to "Hip-Hop",
    "R&B/Soul" to "R&B",
    "Alternative" to "Indie",
    "Dance" to "Electronic",
    "Electronic" to "Electronic",
    "Rock" to "Rock",
    "Jazz" to "Jazz",
    "Latin" to "Latin",
    "Metal" to "Metal",
    "Classical" to "Classical",
    "Blues" to "Blues",
    "Country" to "Country",
    "K-Pop" to "K-Pop",
    "Dangdut" to "Dangdut",
    "Reggae" to "Reggae",
)

private val YTM_GENRES = mapOf(
    "Pop" to "ggMPOg1uX1E5RDhrSXU2WFlQ",
    "Hip-Hop" to "ggMPOg1uX2E4aVJuU05GOVQ0",
    "R&B" to "ggMPOg1uX2JxQ2hxc2J5UFhR",
    "Indie" to "ggMPOg1uX21NWWpBbU01SDgy",
    "Electronic" to "ggMPOg1uX1NPTld3SDN3WGs4",
    "Rock" to "ggMPOg1uXzJKTm5jUEZ5Uzlu",
    "Jazz" to "ggMPOg1uX3lPcDFRaE9wM1BS",
    "Latin" to "ggMPOg1uX29wWTRjMHV1dWN5",
    "Metal" to "ggMPOg1uXzdlSXhKZ0hMV1Z4",
    "Classical" to "ggMPOg1uX1N4VmduTmdUR3dm",
    "Blues" to "ggMPOg1uX2NXUkgxdW0zUHJp",
    "Country" to "ggMPOg1uX1RXcFlyZEpRb1d3",
    "K-Pop" to "ggMPOg1uX0JrbjBDOFFPSzJW",
    "Dangdut" to "ggMPOg1uX2wyOFBacVIxMGxI",
    "Reggae" to "ggMPOg1uX1JUc2lFcDFuUUth",
)

private fun genreSeed(artists: List<String>) = artists.map(::artistKey).filter { it.isNotBlank() }
    .distinct().sorted().joinToString("|")

private fun itunesGenres(artist: String): List<String> {
    val url = Uri.parse("https://itunes.apple.com/search").buildUpon()
        .appendQueryParameter("term", artist)
        .appendQueryParameter("entity", "album")
        .appendQueryParameter("attribute", "artistTerm")
        .appendQueryParameter("country", "US")
        .appendQueryParameter("limit", "40").build().toString()
    val results = JSONObject(String(Music.fetch(url, limit = 1_000_000))).getJSONArray("results")
    return (0 until results.length()).mapNotNull { index ->
        val item = results.optJSONObject(index) ?: return@mapNotNull null
        if (artistKey(item.optString("artistName")) != artistKey(artist)) return@mapNotNull null
        item.optString("primaryGenreName").takeIf { it.isNotBlank() }
    }
}

suspend fun preferredGenres(library: Library, artists: List<String>): List<String> {
    val seeds = artists.filter { it.isNotBlank() }.distinctBy(::artistKey).take(4)
    if (seeds.isEmpty()) return emptyList()
    val seed = genreSeed(seeds)
    val cached = library.cachedGenres(seed)
    if (cached.isNotEmpty()) return cached
    return withContext(Dispatchers.IO) {
        val counts = mutableMapOf<String, Int>()
        seeds.forEach { artist ->
            runCatching { itunesGenres(artist) }.getOrDefault(emptyList()).forEach { raw ->
                val canonical = ITUNES_TO_YTM[raw] ?: return@forEach
                counts[canonical] = (counts[canonical] ?: 0) + 1
            }
        }
        val genres = counts.entries.sortedWith(
            compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key },
        ).map { it.key }.take(2)
        if (genres.isNotEmpty()) library.saveGenres(seed, genres)
        genres
    }
}

private suspend fun genreShelves(labels: List<String>): List<Shelf> = coroutineScope {
    labels.map { label ->
        async(Dispatchers.IO) {
            val params = YTM_GENRES[label] ?: return@async null
            val page = runCatching { Music.catalog("genre:$params") }.getOrNull()
                ?: return@async null
            val cards = officialGenreCards(page)
            if (cards.isEmpty()) null else Shelf("$label ${tr("mix")}", cards.take(14), carousel = true)
        }
    }.map { it.await() }.filterNotNull()
}

suspend fun homeFeed(
    connections: Connections,
    taste: ListeningTaste,
    followed: List<FollowedArtist>,
    saved: List<SavedAlbum>,
    library: Library,
): CatalogPage {
    val account = if (connections.session != null) {
        withContext(Dispatchers.IO) { runCatching { connections.accountHome() }.getOrNull() }
    } else null
    val favorites = library.songs("favorites")
    val accountLikes = account?.shelves?.firstOrNull { it.title.equals(tr("favorites"), ignoreCase = true) }
    val accountPlaylists = account?.shelves?.firstOrNull {
        it.title.equals(tr("your-playlists"), ignoreCase = true)
    }
    val artists = taste.preferredArtists + followed.map { it.title } + saved.map { it.artist }
    val genres = preferredGenres(library, artists)
    val mixes = if (genres.isNotEmpty()) genreShelves(genres) else emptyList()
    val radio = if (taste.seeds.isNotEmpty()) relatedMusic(taste.seeds) else emptyList()
    val base = buildList {
        if (favorites.isNotEmpty()) {
            add(Shelf(tr("favorites"), favorites.map(Card::song), carousel = true))
        } else if (accountLikes != null) {
            add(accountLikes)
        }
        if (accountPlaylists != null) add(accountPlaylists)
        if (saved.isNotEmpty()) add(Shelf(tr("saved-albums"), saved.map { it.toCard() }, carousel = true))
        if (followed.isNotEmpty()) {
            add(Shelf(tr("followed-artists"), followed.map { it.toCard() }, carousel = true))
        }
        addAll(mixes)
    }
    return personalizeHome(CatalogPage(base), taste, radio)
}
