package app.vynl

import android.util.Log
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap

object AudioResolution {
    private val memory = ConcurrentHashMap<String, Song>()
    private val pending = ConcurrentHashMap<String, CompletableFuture<Song>>()
    private val bracketedVideo = Regex(
        """(?i)\s*[\(\[][^)\]]*\b(?:official\s+(?:music\s+)?(?:video|audio|lyric\s+video)|(?:music|lyric)\s+video)\b[^)\]]*[\)\]]""",
    )
    private val trailingVideo = Regex(
        """(?i)\s*(?:[-–—|]\s*)?\bofficial\s+(?:music\s+)?(?:video|audio|lyric\s+video)\b.*$""",
    )

    fun resolve(song: Song, library: Library): CompletableFuture<Song> {
        if (song.local || song.kind == AUDIO_KIND) return CompletableFuture.completedFuture(song)
        memory[song.id]?.let { return CompletableFuture.completedFuture(it) }
        library.audioVersion(song.id)?.let {
            memory[song.id] = it
            return CompletableFuture.completedFuture(it)
        }
        pending[song.id]?.let { return it }
        val future = CompletableFuture.supplyAsync({
            val cached = memory[song.id] ?: library.audioVersion(song.id)
            if (cached != null) {
                memory[song.id] = cached
                cached
            } else {
                val result = findAudio(song)
                if (result != null) {
                    memory[song.id] = result
                    library.saveAudioVersion(song.id, result)
                    result
                } else {
                    Log.w("VynlAudio", "No official audio found for ${song.id} (${song.title})")
                    song
                }
            }
        }, Music.io)
        pending[song.id] = future
        future.whenComplete { _, _ -> pending.remove(song.id, future) }
        return future
    }

    private fun findAudio(song: Song): Song? {
        val query = searchQuery(song)
        if (query.isBlank()) return null
        val all = runCatching { Music.catalog("lookup:all:$query") }.getOrNull()
        val songs = runCatching { Music.catalog("lookup:songs:$query") }.getOrNull()
        val allCards = all?.shelves?.flatMap { it.entries }.orEmpty()
        val songCards = songs?.shelves?.flatMap { it.entries }.orEmpty()
        if (allCards.isEmpty() && songCards.isEmpty()) return null
        val groups = officialSearchGroups(query, "songs", allCards, songCards)
        val card = groups.firstOrNull { it.type == "songs" }?.cards?.firstOrNull {
            it.track != null && it.kind == AUDIO_KIND
        } ?: return null
        return card.track?.copy(kind = AUDIO_KIND)
    }

    internal fun searchQuery(song: Song): String {
        var title = cleanTitle(song.title)
        val artist = song.artist.removeSuffix(" - Topic").trim()
        if (artist.isNotBlank() && title.startsWith("$artist - ", ignoreCase = true)) {
            title = title.drop(artist.length + 3).trim()
        }
        if (title.isBlank()) title = song.title.trim()
        return listOf(title, artist).filter { it.isNotBlank() }.joinToString(" ")
    }

    internal fun cleanTitle(value: String): String = value
        .replace(bracketedVideo, "")
        .replace(trailingVideo, "")
        .trim()
}
