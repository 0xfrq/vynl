
package app.vynl

import org.junit.Assert.*
import org.junit.Test

class SearchPolicyTest {
    private fun audio(id: String, title: String, artist: String, plays: String = "") =
        Card(title, artist, "", "", Song(id, title, artist, ""), kind = "MUSIC_VIDEO_TYPE_ATV", popularity = plays)

    private val joji = audio("nx6EPle_ZrE", "Glimpse of Us", "Joji", "495M plays")
    private val cover = audio("12345678901", "Glimpse of Us", "Another Artist", "44K plays")
    private val video = audio("abcdefghijk", "Joji - Glimpse of Us (Official Video)", "Joji")
        .copy(kind = "MUSIC_VIDEO_TYPE_OMV")
    private val reupload = audio("12345678902", "Glimpse of Us", "Upload Channel").copy(kind = "MUSIC_VIDEO_TYPE_UGC")
    private val artist = Card("Joji", "Artist", "", "UCJoji", null, kind = "MUSIC_PAGE_TYPE_ARTIST")

    @Test fun allIncludesOfficialSongEvenWhenProviderMixedResultsOmitIt() {
        val all = listOf(reupload, cover, artist, video)
        val groups = officialSearchGroups("glimpse of us", "all", all, listOf(cover, joji))
        assertEquals("songs", groups.first().type)
        assertEquals(listOf(joji), groups.first().cards)
        assertTrue(groups.flatMap { it.cards }.none { it == cover || it == reupload })
        assertTrue(groups.flatMap { it.cards }.contains(artist))
    }

    @Test fun songSearchDeduplicatesSameTitleCoversEvenWithAlbumTrackClassification() {
        val namedCover = audio("12345678903", "Glimpse of Us (Joji)", "Cover Singer")
        val speed = audio("12345678904", "Glimpse of Us (Slowed)", "Joji")
        val groups = officialSearchGroups("glimpse of us", "songs", emptyList(), listOf(cover, namedCover, joji, speed))
        assertEquals(listOf(joji), groups.single().cards)
    }

    @Test fun topResultOfficialSongWinsOverAMorePlayedCover() {
        val top = joji.copy(topResult = true)
        val loudCover = audio("12345678906", "Glimpse of Us", "Cover Singer", "900M plays")
        val dropped = audio("12345678907", "Glimpse of Us", "Another Singer", "50M plays")
        val groups = officialSearchGroups("glimpse of us", "all", listOf(loudCover, top, dropped), emptyList())
        assertEquals(listOf(top), groups.first { it.type == "songs" }.cards)
    }

    @Test fun explicitVideoSearchKeepsOfficialArtistVideoOnly() {
        val coverVideo = cover.copy(kind = "MUSIC_VIDEO_TYPE_OMV")
        val groups = officialSearchGroups("glimpse of us", "videos", emptyList(), listOf(joji), listOf(coverVideo, reupload, video))
        assertEquals(listOf(video), groups.single().cards)
    }

    @Test fun artistSearchPrioritizesTheArtistAndRetainsTheirOfficialCatalog() {
        val otherSong = audio("12345678905", "Sanctuary", "Joji")
        val groups = officialSearchGroups("Joji", "all", listOf(artist), listOf(cover, joji, otherSong))
        assertEquals("artists", groups.first().type)
        assertEquals(setOf(joji, otherSong), groups.first { it.type == "songs" }.cards.toSet())
    }

    @Test fun onlyActualArtistPagesAndCuratedPlaylistsAreShown() {
        val profile = Card("Fan", "Profile", "", "UCfan", null, kind = "MUSIC_PAGE_TYPE_USER_CHANNEL")
        val fanPlaylist = Card("Glimpse of Us", "Playlist \u2022 Fan", "", "VLfan", null, kind = "MUSIC_PAGE_TYPE_PLAYLIST")
        val officialPlaylist = Card("Presenting Joji", "Playlist \u2022 YouTube Music", "", "VLofficial", null, kind = "MUSIC_PAGE_TYPE_PLAYLIST")
        val podcast = reupload.copy(kind = "MUSIC_VIDEO_TYPE_PODCAST_EPISODE")
        val groups = officialSearchGroups("glimpse of us", "all", listOf(profile, fanPlaylist, officialPlaylist, podcast), listOf(joji))
        val cards = groups.flatMap { it.cards }
        assertTrue(officialPlaylist in cards)
        assertFalse(profile in cards)
        assertFalse(fanPlaylist in cards)
        assertFalse(podcast in cards)
    }
}

