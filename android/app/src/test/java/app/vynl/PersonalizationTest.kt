package app.vynl

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PersonalizationTest {
    @Test fun repeatedAndLikedTracksRankAboveOneOffPlays() {
        val recent = Song("recent", "Recent", "Other", "")
        val favorite = Song("favorite", "Favorite", "My Artist", "")
        val repeat = Song("repeat", "Repeat", "My Artist", "")
        val taste = ListeningTaste(listOf(recent, repeat, favorite), listOf(favorite), mapOf(repeat.id to 20))
        assertEquals(listOf(repeat, favorite, recent), taste.rotation)
        assertEquals(2, taste.seeds.size)
        assertTrue(taste.relevance(Card.song(Song("new", "New", "My Artist", ""))) >
            taste.relevance(Card.song(Song("unrelated", "Unrelated", "Unknown", ""))))
    }

    @Test fun onDeviceFilesNeverBecomeRemoteRadioSeeds() {
        val local = Song("content://song", "Private", "Private", "")
        val taste = ListeningTaste(listOf(local), listOf(local), emptyMap())
        assertTrue(taste.seeds.isEmpty())
    }
    @Test fun releasesFromFavoriteAndRelatedArtistsLeadTheRegionalCatalog() {
        val favorite = Song("favorite", "Favorite", "Joji", "")
        val related = Song("radio", "Related", "Rex Orange County", "")
        val taste = ListeningTaste(listOf(favorite), listOf(favorite), emptyMap())
        val radio = listOf(Shelf("Radio", listOf(Card.song(related))))
        val unknown = Card("Other release", "Album \u2022 Unknown", "", "MPRE1", null)
        val close = Card("Related release", "Single \u2022 Rex Orange County", "", "MPRE2", null)
        val direct = Card("Favorite release", "Album \u2022 Joji \u2022 2026", "", "MPRE3", null)
        assertEquals(listOf(direct, close, unknown), releaseRanking(listOf(unknown, close, direct), taste, radio))
        assertEquals(listOf("Joji", "Rex Orange County"), releaseArtists(taste, radio))
    }
}
