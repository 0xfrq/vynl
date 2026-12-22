package app.vynl

import org.junit.Assert.assertEquals
import org.junit.Test

class CoverUrlTest {
    @Test fun replacesOnlySupportedImageSizes() {
        val base = "https://lh3.googleusercontent.com/path"
        assertEquals("$base=w1080-h1080-l90-rj", CoverUrl.forSize("$base=w60-h60-l90-rj", 1080))
        assertEquals("$base=w160-h160-c", CoverUrl.forSize("$base=s120-c", 160))
        val video = "https://i.ytimg.com/vi/abcDeFgH123/"
        assertEquals(video + "maxresdefault.jpg", CoverUrl.forSize(video + "hqdefault.jpg", 1080))
        for (url in listOf("$base=s50?x=2", "https://example.org/a=w20-h20", "")) {
            assertEquals(url, CoverUrl.forSize(url, 1080))
        }
    }
}
