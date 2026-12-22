package app.vynl

import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.zip.ZipInputStream

data class ImportList(val title: String, val tracks: List<Song>, val preview: Boolean = false)

object SpotifyImport {
    private val uri = Regex("""(?:https://open\.spotify\.com/(?:intl-[a-zA-Z-]+/|embed/)?playlist/|spotify:playlist:)([A-Za-z0-9]{22})(?=$|[/?#\s])""")
    private val next = Regex("""<script\b[^>]*\bid=["']__NEXT_DATA__["'][^>]*>""")
    private val playlistFile = Regex("""(?i)(?:.*/)?playlist\d*\.json""")

    fun id(text: String): String? {
        val value = text.trim()
        if (value.matches(Regex("[a-zA-Z0-9]{22}"))) return value
        return uri.find(value)?.groupValues?.get(1)
    }

    fun publicPlaylist(input: String): ImportList {
        val code = requireNotNull(id(input))
        val page = Music.fetch("https://open.spotify.com/embed/playlist/$code", limit = 4000000)
        return parseEmbed(String(page), code)
    }

    fun parseEmbed(page: String, code: String): ImportList {
        val start = requireNotNull(next.find(page)).range.last + 1
        val end = page.indexOf("</script>", start)
        require(end > start)
        val entity = JSONObject(page.substring(start, end)).getJSONObject("props")
            .getJSONObject("pageProps").getJSONObject("state").getJSONObject("data").getJSONObject("entity")
        require(entity.getString("id") == code)
        val list = entity.getJSONArray("trackList")
        val tracks = (0 until list.length()).mapNotNull { index ->
            val item = list.optJSONObject(index) ?: return@mapNotNull null
            if (!item.optString("uri").startsWith("spotify:track:")) return@mapNotNull null
            song(item.optString("title"), item.optString("subtitle"), index)
        }
        require(tracks.isNotEmpty())
        return ImportList(entity.getString("name"), tracks, preview = true)
    }

    private fun song(title: String, artist: String, index: Int): Song? {
        val name = title.trim().take(350)
        val by = artist.trim().take(240)
        if (name.isBlank() || by.isBlank() || name == "null" || by == "null") return null
        return Song("source-$index", name, by, "")
    }

    fun fromJson(json: String): List<ImportList> {
        val playlists = JSONObject(json.removePrefix("\uFEFF")).getJSONArray("playlists")
        return (0 until playlists.length()).mapNotNull { i ->
            val source = playlists.getJSONObject(i)
            val items = source.optJSONArray("items") ?: return@mapNotNull null
            val songs = (0 until items.length()).mapNotNull row@{ index ->
                val track = items.optJSONObject(index)?.optJSONObject("track") ?: return@row null
                song(track.optString("trackName"), track.optString("artistName"), index)
            }
            if (songs.isEmpty()) null else ImportList(source.getString("name"), songs)
        }
    }

    fun fromFile(stream: InputStream): List<ImportList> {
        var remaining = 12 * 1024 * 1024
        fun read(input: InputStream): List<ImportList> {
            val out = ByteArrayOutputStream()
            val block = ByteArray(16384)
            while (true) {
                val n = input.read(block)
                if (n < 0) break
                remaining -= n
                require(remaining >= 0)
                out.write(block, 0, n)
            }
            return fromJson(out.toString("UTF-8"))
        }
        val input = BufferedInputStream(stream)
        input.mark(4)
        val zip = input.read() == 80 && input.read() == 75
        input.reset()
        if (!zip) return read(input)
        val lists = mutableListOf<ImportList>()
        ZipInputStream(input).use { archive ->
            var entries = 0
            var skipped = 0L
            val block = ByteArray(16384)
            while (true) {
                val entry = archive.nextEntry ?: break
                require(++entries <= 2000)
                if (playlistFile.matches(entry.name)) lists.addAll(read(archive))
                else while (true) {
                    val n = archive.read(block)
                    if (n < 0) break
                    skipped += n
                    require(skipped <= 128L * 1024 * 1024)
                }
            }
        }
        return lists
    }

    private val decorations = Regex("""(?i)\s*[(\[](?:official (?:music )?(?:video|audio)|lyrics?|feat\.? [^\])]+)[)\]]""")
    private fun clean(text: String) = text.lowercase().replace(Regex("""[^\p{L}\p{N}]"""), "")
    private fun title(s: Song) = clean(s.title.replace(decorations, ""))
    private fun artists(s: Song) = s.artist.removeSuffix(" - Topic").split(", ", " & ", " feat. ")
        .map(::clean).filter { it.isNotEmpty() }.toSet()

    fun match(source: Song, hits: List<Song>): Song? {
        val expected = title(source)
        val artist = artists(source)
        if (expected.isBlank() || artist.isEmpty()) return null
        val candidates = hits.filter { title(it) == expected && artists(it).any(artist::contains) }
        return candidates.firstOrNull { clean(it.title) == clean(source.title) } ?: candidates.firstOrNull()
    }

    fun search(source: Song) = Music.browse("search:" + source.title + " " + source.artist.substringBefore(", "))
}
