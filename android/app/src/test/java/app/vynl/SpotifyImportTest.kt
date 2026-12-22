package app.vynl

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SpotifyImportTest {
    private val code = "37i9dQZF1DXcBWIGoYBM5M"
    private val file = """{"playlists":[{"name":"My mix","items":[
        {"track":{"trackName":"One","artistName":"A"}},
        {"episode":{}},{"track":null},
        {"track":{"trackName":"Two","artistName":"B"}},
        {"track":{"trackName":"One","artistName":"A"}}
    ]},{"name":"Empty","items":[]}]}"""

    @Test fun acceptsPlaylistLinksOnly() {
        assertEquals(code, SpotifyImport.id("Try https://open.spotify.com/intl-id/playlist/$code?si=abc"))
        assertEquals(code, SpotifyImport.id("spotify:playlist:$code"))
        assertNull(SpotifyImport.id("https://open.spotify.com/album/$code"))
        assertNull(SpotifyImport.id("https://example.com/playlist/$code"))
        assertNull(SpotifyImport.id("spotify:playlist:" + code + "0"))
    }

    @Test fun publicPreviewChecksIdAndExcludesEpisodes() {
        val page = """<script id="__NEXT_DATA__" type="application/json">{"props":{"pageProps":{"state":{"data":{
            "entity":{"id":"$code","name":"Sample","trackList":[
                {"uri":"spotify:track:a","title":"Intro","subtitle":"Sam"},
                {"uri":"spotify:episode:b","title":"Extra","subtitle":"Sam"}]}}}}}}</script>"""
        val parsed = SpotifyImport.parseEmbed(page, code)
        assertTrue(parsed.preview)
        assertEquals("Intro", parsed.tracks.single().title)
        assertThrows(IllegalArgumentException::class.java) { SpotifyImport.parseEmbed(page, "another") }
    }

    @Test fun readsOnlyPlaylistFilesAndKeepsRepeatedTracksInOrder() {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { out ->
            for (name in listOf("Other.json", "Spotify Account Data/Playlist1.json", "Playlist2.json")) {
                out.putNextEntry(ZipEntry(name))
                out.write(file.toByteArray())
                out.closeEntry()
            }
        }
        val original = SpotifyImport.fromFile(("\uFEFF" + file).byteInputStream()).single()
        assertEquals(listOf("One", "Two", "One"), original.tracks.map { it.title })
        assertEquals(listOf(original, original), SpotifyImport.fromFile(bytes.toByteArray().inputStream()))
        assertTrue(runCatching { SpotifyImport.fromFile("{}".byteInputStream()) }.isFailure)
    }

    @Test fun checksArtistAndVersionBeforeMatching() {
        val source = Song("source-1", "Heart", "Jun, Val", "")
        val edit = Song("1", "Heart (Live)", "Jun", "")
        val other = Song("2", "Heart", "Lee", "")
        val audio = Song("3", "Heart [Official Audio]", "Jun - Topic", "")
        assertNull(SpotifyImport.match(source, listOf(edit, other)))
        assertEquals(audio, SpotifyImport.match(source, listOf(edit, other, audio)))
    }
}
