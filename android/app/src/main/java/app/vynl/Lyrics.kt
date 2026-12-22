package app.vynl

import android.net.Uri
import org.json.JSONArray
import kotlin.math.abs

data class Line(val ms: Int, val text: String)

object Lyrics {
    private val cache = android.util.LruCache<String, List<Line>>(12)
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
        cache.get(song.id)?.let { return it }
        val title = song.title.replace(Regex("""(?i)\s*[(\[](?:official |lyric )?(?:audio|music video|video|lyrics?|visualizer|hd|4k)[)\]]"""), "").trim()
        val url = Uri.parse("https://lrclib.net/api/search").buildUpon()
            .appendQueryParameter("artist_name", song.artist.removeSuffix(" - Topic"))
            .appendQueryParameter("track_name", title).build()
        val results = JSONArray(String(Music.fetch(url.toString(), limit = 1_000_000)))
        val hit = (0 until results.length()).map { results.getJSONObject(it) }
            .filter { !it.optBoolean("instrumental") && (!it.isNull("syncedLyrics") || !it.isNull("plainLyrics")) }
            .filter { duration == 0 || abs(it.optDouble("duration") * 1000 - duration) <= 5000 }
            .minByOrNull { (if (it.isNull("syncedLyrics")) 10000 else 0) +
                (if (duration == 0) 0.0 else abs(it.optDouble("duration") * 1000 - duration)) }
            ?: return emptyList()
        val lines = parse(hit.optString("syncedLyrics")).ifEmpty {
            if (hit.isNull("plainLyrics")) emptyList()
            else hit.getString("plainLyrics").lineSequence().filter(String::isNotBlank)
                .take(800).map { Line(-1, it) }.toList()
        }
        if (lines.isNotEmpty()) cache.put(song.id, lines)
        return lines
    }
}
