package app.vynl

import org.junit.Assert.*
import org.junit.Test

class PlaylistSyncTest {
    private val link = Link(Playlist("abc", "Mix"), Playlist("def", "Lagu"))
    private val a = Song("id1", "Song (Official Audio)", "Artist - Topic", "")
    private val b = Song("id2", "Song", "Artist", "")

    @Test fun skipsExistingInBothDirectionsWithoutCallingSearch() {
        assertTrue(Matching.plan(link, true, listOf(b), listOf(a)) { error("searched") }.isEmpty())
        assertTrue(Matching.plan(link, false, listOf(a), listOf(b)) { error("searched") }.isEmpty())
    }

    @Test fun oneWritePerTrackWithFreshDestination() {
        val other = b.copy(id = "other", title = "Other")
        assertEquals(listOf(other), Matching.missing(listOf(a), listOf(b, other, other)))
        assertTrue(Matching.missing(listOf(other), listOf(other)).isEmpty())
    }

    @Test fun uncertainMatchesNeedReview() {
        val suggestions = Matching.plan(link, true, listOf(b, b), emptyList()) {
            listOf(a.copy(artist = "Another artist"))
        }
        assertFalse(suggestions.single().sure)
        assertEquals(link.youtube, suggestions.single().destination)
        val duplicate = Matching.plan(link, false, listOf(a), emptyList()) { listOf(b, b.copy(id = "dup")) }
        assertFalse(duplicate.single().sure)
        assertEquals(link.spotify, duplicate.single().destination)
    }

    @Test fun distinguishesVersionsAndReportsMissingSongs() {
        val live = a.copy(id = "live", title = "Song (Live)")
        val rows = Matching.plan(link, false, listOf(a, live), emptyList()) {
            if (it.id == "live") emptyList() else listOf(b)
        }
        assertEquals(2, rows.size)
        assertTrue(rows[0].sure)
        assertNull(rows[1].match)
        assertEquals(link, Link.parse(link.json()))
    }

    @Test fun syncedLyricsSupportMultipleTimestamps() {
        assertEquals(listOf(12300,62450), Lyrics.parse("[ar:Test]\n[01:02.45][00:12.3]Line").map { it.ms })
    }

    @Test fun choosesOnlyAudioRenditionsFromMediaHosts() {
        val master = """
            #EXT-X-MEDIA:TYPE=VIDEO,GROUP-ID="234",URI="https://x.googlevideo.com/video"
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="234",URI="https://x.googlevideo.com/music"
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="233",URI="https://x.googlevideo.com/low"
        """.trimIndent()
        assertEquals("https://x.googlevideo.com/music", audioRendition(master, false, ""))
        assertEquals("https://x.googlevideo.com/low", audioRendition(master, true, ""))
        assertNull(audioRendition(master.replace("googlevideo.com", "example.org"), true, ""))
    }
}
