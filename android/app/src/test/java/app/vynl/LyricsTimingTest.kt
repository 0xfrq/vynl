
package app.vynl

import org.junit.Assert.*
import org.junit.Test

class LyricsTimingTest {
    @Test fun ordinaryLrcRetainsOnlyLineTimestamps() {
        val lines = Lyrics.parse("[00:01.00]First line\n[00:04.50]Second line")
        assertEquals(listOf(1000, 4500), lines.map { it.ms })
        assertTrue(lines.all { it.parts.isEmpty() })
        assertEquals(1, LyricSheet(lines).timing)
    }

    @Test fun enhancedLrcPreservesRealStartsAndAvailableEnds() {
        val line = Lyrics.parse("[00:01.00]<00:01.20>Hello <00:02.80>world<00:03.40>").single()
        assertEquals("Hello world", line.text)
        assertEquals(listOf(TimedPart(1200, 2800, 0, 6), TimedPart(2800, 3400, 6, 11)), line.parts)
        assertEquals(0f, line.parts[1].fraction(2700), 0.001f)
        assertEquals(0.5f, line.parts[1].fraction(3100), 0.001f)
        assertEquals(1f, line.parts[1].fraction(3400), 0.001f)
    }

    @Test fun missingLastWordEndDoesNotInventDuration() {
        val line = Lyrics.parse("[00:01.00]<00:01.10>One <00:02.00>two").single()
        assertEquals(TimedPart(2000, 2000, 4, 7), line.parts.last())
        assertEquals(1f, line.parts.last().fraction(2000), 0.001f)
    }

    @Test fun ttmlCanMixRealWordAndLineTiming() {
        val lines = Lyrics.parseTtml("""
            <tt xmlns="http://www.w3.org/ns/ttml"><body><div>
              <p begin="1.0s" end="4.0s"><span begin="1.2s" end="1.7s">One</span> <span begin="2.3s" end="3.9s">two</span></p>
              <p begin="5.0s" end="7.0s">Line only</p>
              <p begin="8.0s" end="11.0s"><span begin="8.0s" end="9.0s">Mixed</span> untimed text</p>
            </div></body></tt>
        """.trimIndent())
        assertEquals(3, lines.size)
        assertEquals("One two", lines[0].text)
        assertEquals(listOf(TimedPart(1200, 1700, 0, 3), TimedPart(2300, 3900, 4, 7)), lines[0].parts)
        assertEquals(4000, lines[0].end)
        assertTrue(lines[1].parts.isEmpty())
        assertTrue(lines[2].parts.isEmpty())
    }

    @Test fun yrcAndQrcUseTheirOwnTimestamps() {
        val yrc = Lyrics.parseYrc("[1000,2500](1100,350,0)First (2100,1200,0)last").single()
        val qrc = Lyrics.parseQrc("[1000,2500]First (1100,350)last(2100,1200)").single()
        assertEquals(yrc, qrc)
        assertEquals("First last", yrc.text)
        assertEquals(listOf(TimedPart(1100, 1450, 0, 6), TimedPart(2100, 3300, 6, 10)), yrc.parts)
        assertEquals(1f, yrc.parts[0].fraction(1700), 0.001f)
        assertEquals(0f, yrc.parts[1].fraction(1700), 0.001f)
    }

    @Test fun richerProviderWinsAndPlainStaysUnsynced() {
        val plain = LyricSheet(listOf(Line(-1, "Text")))
        val line = LyricSheet(Lyrics.parse("[00:01.00]Text"))
        val word = LyricSheet(Lyrics.parseYrc("[1000,500](1000,500,0)Text"))
        assertEquals(word, Lyrics.best(listOf(line, plain, word)))
        assertEquals(line, Lyrics.best(listOf(plain, line)))
        assertEquals(0, plain.timing)
        assertNull(Lyrics.best(listOf(LyricSheet(emptyList()))))
    }

    @Test fun proxyStreamPreservesProviderTiming() {
        val body = """event: lyrics
data: {"provider":"qq","results":{"lyrics":"{\"lyrics\":\"[1000,1000]Hello(1000,1000)\"}"}}

event: lyrics
data: {"provider":"lrclib","results":{"synced":"[00:01.00]Hello"}}

"""
        val sheets = Lyrics.parseProviderStream(body)
        assertEquals(listOf(2, 1), sheets.map { it.timing })
        assertEquals("QQ Music", Lyrics.best(sheets)?.credits?.single()?.name)
    }
    @Test fun lineTimingMetadataDoesNotBecomeWordTiming() {
        val line = Lyrics.parseTtml("""<tt xmlns:itunes="urn:itunes" itunes:timing="Line"><body><div>
            <p begin="1s" end="4s"><span begin="1s" end="4s">Entire sentence here</span></p>
        </div></body></tt>""").single()
        assertTrue(line.parts.isEmpty())
        assertEquals(1, LyricSheet(listOf(line)).timing)
        val only = Lyrics.parse("[00:01.00]<00:01.00>Entire sentence here").single()
        assertTrue(only.parts.isEmpty())
    }
}
