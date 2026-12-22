package app.vynl

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CatalogTest {
    @Test fun aBrowseTargetNeverEntersTheQueue() {
        val page = JSONObject("""{"shelves":[{"title":"Results","items":[{"title":"Album","browseId":"MPRE12345"},
            {"title":"Artist","browseId":"UC123"},{"title":"Song","id":"12345678901"},{"title":"Bad","id":"../xyz"}]}],
            "signed":true,"chips":[],"suggestions":["mix"]}""")
        val guest = CatalogPage.parse(page, false)
        assertFalse(guest.signed)
        assertTrue(CatalogPage.parse(page, true).signed)
        assertEquals("mix", guest.suggestions.single())
        val shelf = guest.shelves.single()
        assertEquals(3, shelf.entries.size)
        assertTrue(shelf.entries[1].artist)
        assertEquals("Song", shelf.songs.single().title)
    }

    @Test fun aContinuationKeepsTheOrderAndStopsOnRepeatedTokens() {
        val song = Song("12345678901", "Song", "Artist", "")
        val page = CatalogPage.tracks(listOf(song)).copy(continuation = "token")
        assertEquals("album.jpg", page.albumArt("album.jpg").shelves.single().songs.single().art)
        val appended = page.append(page)
        assertEquals(listOf(song, song), appended.shelves.single().songs)
        assertTrue(appended.continuation.isEmpty())
    }
}
