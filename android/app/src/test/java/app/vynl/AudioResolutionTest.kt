package app.vynl

import org.junit.Assert.assertEquals
import org.junit.Test

class AudioResolutionTest {
    @Test fun videoTitlesResolveToTheSongQuery() {
        assertEquals("Dalam Hitungan Feast", AudioResolution.searchQuery(
            Song("11111111111", "Dalam Hitungan", "Feast", ""),
        ))
        assertEquals("Dalam Hitungan .Feast", AudioResolution.searchQuery(
            Song("11111111111", ".Feast - Dalam Hitungan (Official Music Video)", ".Feast", ""),
        ))
        assertEquals("Dalam Hitungan .Feast", AudioResolution.searchQuery(
            Song("11111111111", "Dalam Hitungan [Official Lyric Video]", ".Feast", ""),
        ))
    }

    @Test fun ordinaryTitlesKeepTheWordVideo() {
        assertEquals("Video Games Lana Del Rey", AudioResolution.searchQuery(
            Song("11111111111", "Video Games", "Lana Del Rey", ""),
        ))
    }
}
