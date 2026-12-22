package app.vynl

import org.junit.Assert.*
import org.junit.Test

class PlaylistPageTest {
    @Test fun filteringKeepsQueueIndexesAndUnmatchedSongs() {
        val one = Song("12345678901", "Same", "Alice", "art")
        val two = Song("12345678902", "Night", "Tom", "")
        val missing = Song("source-2", "Lost", "Alice", "")
        val page = PlaylistPage("Test", "Vynl", "", listOf(one, missing, two, one))
        assertEquals(listOf(one, two, one), page.playable)
        assertArrayEquals(intArrayOf(0, -1, 1, 2), page.positions)
        page.query = "ALI"
        assertEquals(listOf(0, 1, 3), page.visible())
        page.query = "Night"
        assertEquals(1, page.positions[page.visible().single()])
        assertTrue(page.missing(1))
    }
}
