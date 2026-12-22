package app.vynl

import android.net.Uri
import org.json.JSONArray
import kotlin.math.abs

data class Line(val ms: Int, val text: String)

object Lyrics {
    private val timestamp = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")
    fun parse(text: String): List<Line> = text.lineSequence().flatMap { raw ->
        val words = timestamp.replace(raw, "").trim()
        timestamp.findAll(raw).mapNotNull { match ->
            val (_, min, sec, fraction) = match.groupValues
            if (sec.toInt() > 59 || words.isBlank()) null
            else Line(min.toInt() * 60000 + sec.toInt() * 1000 + fraction.padEnd(3,'0').toInt(), words)
        }
    }.sortedBy { it.ms }.take(800).toList()

    // Request only when the listener opens lyrics. Keep local file names on the device.
    fun load(song: Song, duration: Int): List<Line> {
        if (song.local || song.artist.isBlank()) return emptyList()
        val url = Uri.parse("https://lrclib.net/api/search").buildUpon()
            .appendQueryParameter("artist_name", song.artist)
            .appendQueryParameter("track_name", song.title).build()
        val results = JSONArray(String(Music.fetch(url.toString(), limit = 1_000_000)))
        val hit = (0 until results.length()).map { results.getJSONObject(it) }
            .filter { !it.optBoolean("instrumental") && !it.isNull("syncedLyrics") }
            .filter { duration == 0 || abs(it.optDouble("duration") * 1000 - duration) <= 3000 }
            .minByOrNull { abs(it.optDouble("duration") * 1000 - duration) }
        return parse(hit?.optString("syncedLyrics").orEmpty())
    }
}
