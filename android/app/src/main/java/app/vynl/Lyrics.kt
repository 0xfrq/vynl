
package app.vynl

import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import java.io.StringReader
import java.net.URLEncoder
import java.text.Normalizer
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.abs
import kotlin.math.roundToInt

data class TimedPart(val start: Int, val end: Int, val from: Int, val to: Int) {
    fun fraction(position: Int): Float = when {
        position < start -> 0f
        position >= end -> 1f
        else -> (position - start).toFloat() / (end - start)
    }
}

data class Line(
    val ms: Int,
    val text: String,
    val parts: List<TimedPart> = emptyList(),
    val end: Int? = null,
)

data class LyricCredit(val name: String, val url: String? = null)
data class LyricSheet(val lines: List<Line>, val credits: List<LyricCredit> = emptyList()) {
    val timing get() = when {
        lines.any { it.parts.isNotEmpty() } -> 2
        lines.any { it.ms >= 0 } -> 1
        else -> 0
    }
}

object Lyrics {
    private val cache = LinkedHashMap<Pair<String, Int>, LyricSheet>(12, 0.75f, true)
    private val timestamp = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")
    private val wordStamp = Regex("""<(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?>""")
    private val timedHeader = Regex("""^\[(\d+),(\d+)]""")
    private val yrcStamp = Regex("""\((\d+),(\d+),-?\d+\)""")
    private val qrcStamp = Regex("""\((\d+),(\d+)\)""")

    private fun actualParts(text: String, complete: Boolean, parts: List<TimedPart>): List<TimedPart> {
        if (!complete || (parts.size == 1 && text.trim().any(Char::isWhitespace))) return emptyList()
        return parts
    }

    private fun lrcTime(match: MatchResult): Int? {
        val (_, min, sec, fraction) = match.groupValues
        if (sec.toInt() > 59) return null
        return min.toInt() * 60000 + sec.toInt() * 1000 + fraction.padEnd(3, '0').toInt()
    }

    fun parse(text: String): List<Line> = text.lineSequence().flatMap { raw ->
        val body = timestamp.replace(raw, "").trim()
        val marks = wordStamp.findAll(body).toList()
        val plain = wordStamp.replace(body, "")
        val lineTimes = timestamp.findAll(raw).mapNotNull(::lrcTime).toList()
        val firstTime = lineTimes.firstOrNull() ?: return@flatMap emptySequence()
        val prefix = body.substring(0, marks.firstOrNull()?.range?.first ?: body.length)
        val parts = mutableListOf<TimedPart>()
        var offset = prefix.length
        var complete = prefix.isBlank()
        for ((index, mark) in marks.withIndex()) {
            val next = marks.getOrNull(index + 1)
            val content = body.substring(mark.range.last + 1, next?.range?.first ?: body.length)
            val start = lrcTime(mark)
            val end = next?.let(::lrcTime)
            if (content.isNotBlank()) {
                if (start == null || (end != null && end < start)) complete = false
                else parts.add(TimedPart(start, end ?: start, offset, offset + content.length))
            }
            offset += content.length
        }
        lineTimes.asSequence().filter { plain.isNotBlank() }.map { ms ->
            val shift = ms - firstTime
            Line(ms, plain, actualParts(plain, complete, parts).map { it.copy(start = it.start + shift, end = it.end + shift) })
        }
    }.sortedBy { it.ms }.take(800).toList()

    private fun stampMillis(value: String): Int? = value.toIntOrNull()?.takeIf { it in 0..86_400_000 }

    private fun timedLines(text: String, before: Boolean): List<Line> = text.lineSequence().mapNotNull { raw ->
        val header = timedHeader.find(raw.trim()) ?: return@mapNotNull null
        val start = stampMillis(header.groupValues[1]) ?: return@mapNotNull null
        val duration = stampMillis(header.groupValues[2]) ?: return@mapNotNull null
        val body = raw.trim().substring(header.range.last + 1)
        val stamps = (if (before) yrcStamp else qrcStamp).findAll(body).toList()
        if (stamps.isEmpty()) return@mapNotNull null
        val plain = StringBuilder()
        val parts = mutableListOf<TimedPart>()
        var complete = true
        fun append(content: String, stamp: MatchResult?) {
            val from = plain.length
            plain.append(content)
            if (content.isBlank()) return
            val at = stamp?.groupValues?.get(1)?.let(::stampMillis)
            val length = stamp?.groupValues?.get(2)?.let(::stampMillis)
            if (at == null || length == null) complete = false
            else parts.add(TimedPart(at, at + length, from, plain.length))
        }
        if (before) {
            append(body.substring(0, stamps.first().range.first), null)
            for ((index, stamp) in stamps.withIndex()) {
                append(body.substring(stamp.range.last + 1, stamps.getOrNull(index + 1)?.range?.first ?: body.length), stamp)
            }
        } else {
            var previous = 0
            for (stamp in stamps) {
                append(body.substring(previous, stamp.range.first), stamp)
                previous = stamp.range.last + 1
            }
            append(body.substring(previous), null)
        }
        val value = plain.toString()
        if (value.isBlank() || creditLine(value)) null
        else Line(start, value, actualParts(value, complete, parts), start + duration)
    }.sortedBy { it.ms }.take(800).toList()

    fun parseYrc(text: String) = timedLines(text, before = true)
    fun parseQrc(text: String) = timedLines(text, before = false)

    private fun creditLine(text: String): Boolean = text.trimStart().let {
        Regex("""^(?:\u4f5c\u8bcd|\u4f5c\u66f2|\u7f16\u66f2|\u5236\u4f5c\u4eba|\u7248\u6743|\u6b4c\u624b|lyrics by|written by)\s*[:\uFF1A]""", RegexOption.IGNORE_CASE).containsMatchIn(it)
    }

    internal fun ttmlTime(raw: String): Int? {
        val text = raw.trim()
        val units = listOf("ms" to 1.0, "h" to 3_600_000.0, "m" to 60_000.0, "s" to 1000.0)
        val unit = units.firstOrNull { text.endsWith(it.first) }
        val ms = if (unit != null) {
            (text.removeSuffix(unit.first).toDoubleOrNull() ?: return null) * unit.second
        } else {
            val fields = text.split(':').map { it.toDoubleOrNull() ?: return null }
            if (fields.size !in 1..3) return null
            fields.fold(0.0) { sum, n -> sum * 60 + n } * 1000
        }
        return ms.takeIf { it.isFinite() && it in 0.0..86_400_000.0 }?.roundToInt()
    }

    private fun Element.attr(name: String): String {
        for (index in 0 until attributes.length) {
            val attribute = attributes.item(index)
            if (attribute.nodeName.substringAfter(':') == name) return attribute.nodeValue.orEmpty()
        }
        return ""
    }

    fun parseTtml(raw: String): List<Line> {
        if (raw.isBlank() || raw.contains("<!DOCTYPE", ignoreCase = true)) return emptyList()
        return runCatching {
            val factory = DocumentBuilderFactory.newInstance()
            factory.isNamespaceAware = false
            runCatching { factory.setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            val builder = factory.newDocumentBuilder()
            builder.setEntityResolver { _, _ -> throw SAXException("External lyric entity") }
            val document = builder.parse(InputSource(StringReader(raw)))
            val elements = document.getElementsByTagName("*")
            val lineOnly = document.documentElement.attr("timing").equals("line", true)
            (0 until elements.length).asSequence().mapNotNull { elements.item(it) as? Element }
                .filter { it.tagName.substringAfter(':') == "p" && generateSequence(it.parentNode) { n -> n.parentNode }.any { n -> n.nodeName.substringAfter(':') == "body" } }
                .mapNotNull(::ttmlLine).map { if (lineOnly) it.copy(parts = emptyList()) else it }
                .sortedBy { it.ms }.take(800).toList()
        }.getOrDefault(emptyList())
    }

    private fun ttmlLine(paragraph: Element): Line? {
        val text = StringBuilder()
        val parts = mutableListOf<TimedPart>()
        var complete = true
        fun visit(node: Node, timing: Pair<Int, Int>? = null) {
            if (node.nodeType == Node.TEXT_NODE || node.nodeType == Node.CDATA_SECTION_NODE) {
                val value = node.nodeValue.orEmpty()
                val from = text.length
                text.append(value)
                if (value.isNotBlank()) {
                    if (timing == null) complete = false
                    else parts.add(TimedPart(timing.first, timing.second, from, text.length))
                }
            } else if (node is Element) {
                val role = node.attr("role")
                if (role in setOf("x-translation", "x-roman", "x-romanization", "x-translation-group")) return
                val begin = ttmlTime(node.attr("begin"))
                val end = ttmlTime(node.attr("end")) ?: begin?.let { start -> ttmlTime(node.attr("dur"))?.let { start + it } }
                val inherited = if (begin != null && end != null && end >= begin) begin to end else timing
                if (node !== paragraph && role == "x-bg" && text.isNotEmpty() && !text.last().isWhitespace()) text.append(' ')
                for (i in 0 until node.childNodes.length) visit(node.childNodes.item(i), inherited)
            }
        }
        // A paragraph's timestamp is a line timestamp. Only its child spans can supply word timing.
        for (i in 0 until paragraph.childNodes.length) visit(paragraph.childNodes.item(i))
        val start = ttmlTime(paragraph.attr("begin")) ?: parts.minOfOrNull { it.start } ?: return null
        val end = ttmlTime(paragraph.attr("end")) ?: ttmlTime(paragraph.attr("dur"))?.let { start + it }
        if (text.isBlank() || creditLine(text.toString())) return null
        val merged = mutableListOf<TimedPart>()
        for (part in parts) {
            val last = merged.lastOrNull()
            if (last != null && last.start == part.start && last.end == part.end && last.to == part.from) {
                merged[merged.lastIndex] = last.copy(to = part.to)
            } else merged.add(part)
        }
        return Line(start, text.toString(), actualParts(text.toString(), complete, merged), end?.takeIf { it >= start })
    }

    private fun plain(text: String) = text.lineSequence().filter(String::isNotBlank).take(800).map { Line(-1, it) }.toList()

    internal fun best(sheets: List<LyricSheet>): LyricSheet? = sheets.filter { it.lines.isNotEmpty() }.maxByOrNull { it.timing }

    private fun normalized(value: String) = Normalizer.normalize(value, Normalizer.Form.NFKC)
        .lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }

    private fun cleanedTitle(title: String) = title.replace(Regex("""(?i)\s*[(\[](?:official |lyric )?(?:audio|music video|video|lyrics?|visualizer|hd|4k)[)\]]"""), "").trim()

    private fun unison(song: Song, title: String, artist: String, duration: Int): LyricSheet? {
        val url = Uri.parse("https://unison.betterlyrics.org/lyrics").buildUpon()
            .appendQueryParameter("v", song.id).appendQueryParameter("song", title)
            .appendQueryParameter("artist", artist).appendQueryParameter("duration", (duration / 1000).toString()).build()
        val data = try {
            JSONObject(String(Music.fetch(url.toString(), limit = 1_000_000))).optJSONObject("data")
        } catch (error: HttpFailure) {
            if (error.status == 404) return null
            throw error
        } ?: return null
        val text = data.optString("lyrics")
        val lines = when (data.optString("format")) {
            "ttml" -> parseTtml(text)
            "lrc" -> parse(text)
            "plain" -> plain(text)
            else -> emptyList()
        }
        val id = data.optString("videoId", song.id).takeIf { it.matches(Regex("[A-Za-z0-9_-]{11}")) } ?: song.id
        val credits = mutableListOf(LyricCredit("Unison", "https://unison.betterlyrics.org/song/$id"))
        data.optJSONObject("submitter")?.let { submitter ->
            val name = submitter.optString("displayName")
            val key = submitter.optString("keyId")
            if (name.isNotBlank() && key.matches(Regex("[A-Za-z0-9_-]{1,128}"))) {
                credits.add(LyricCredit(name, "https://unison.betterlyrics.org/curator/$key"))
            }
        }
        val lineOnly = data.optString("syncType").lowercase(Locale.ROOT) in setOf("line", "linesync", "line-synced")
        val timedLines = if (lineOnly) lines.map { it.copy(parts = emptyList()) } else lines
        return LyricSheet(timedLines, credits).takeIf { timedLines.isNotEmpty() }
    }

    private fun names(item: JSONObject): List<String> = listOf(item.optString("name")) +
        listOf("alia", "alias", "tns", "transNames").flatMap { key ->
            val list = item.optJSONArray(key) ?: JSONArray()
            (0 until list.length()).map { list.optString(it) }
        }

    private fun netease(title: String, artist: String, duration: Int): LyricSheet? {
        if (duration <= 0) return null
        val host = "https://music.163.com"
        fun get(url: String) = JSONObject(String(Music.fetch(url, limit = 1_000_000, agent = "Mozilla/5.0", referer = host)))
        val url = Uri.parse("$host/api/cloudsearch/pc").buildUpon().appendQueryParameter("s", "$title $artist")
            .appendQueryParameter("type", "1").appendQueryParameter("limit", "10").build()
        val songs = get(url.toString()).optJSONObject("result")?.optJSONArray("songs") ?: return null
        val songName = normalized(title)
        val artistName = normalized(artist)
        val matches = (0 until songs.length()).mapNotNull { songs.optJSONObject(it) }.filter { item ->
            val length = item.optInt("dt", item.optInt("duration"))
            val artists = item.optJSONArray("ar") ?: item.optJSONArray("artists") ?: JSONArray()
            abs(length - duration) <= 4000 && names(item).any { normalized(it) == songName } &&
                (0 until artists.length()).mapNotNull { artists.optJSONObject(it) }.any { names(it).any { name -> normalized(name) == artistName } }
        }.sortedBy { abs(it.optInt("dt", it.optInt("duration")) - duration) }.take(3)
        val credits = listOf(LyricCredit("NetEase Cloud Music"))
        var fallback: LyricSheet? = null
        for (item in matches) {
            val id = item.optLong("id")
            if (id <= 0) continue
            val data = get("$host/api/song/lyric/v1?id=$id&lv=-1&kv=-1&yv=-1")
            val word = parseYrc(data.optJSONObject("yrc")?.optString("lyric").orEmpty())
            if (word.any { it.parts.isNotEmpty() }) return LyricSheet(word, credits)
            val line = parse(data.optJSONObject("lrc")?.optString("lyric").orEmpty()).filterNot { creditLine(it.text) }
            if (fallback == null && line.isNotEmpty()) fallback = LyricSheet(line, credits)
        }
        return fallback
    }

    private fun lrclib(title: String, artist: String, duration: Int): LyricSheet? {
        val url = Uri.parse("https://lrclib.net/api/search").buildUpon()
            .appendQueryParameter("artist_name", artist).appendQueryParameter("track_name", title).build()
        val results = JSONArray(String(Music.fetch(url.toString(), limit = 1_000_000)))
        val hit = (0 until results.length()).map { results.getJSONObject(it) }
            .filter { !it.optBoolean("instrumental") && (!it.isNull("syncedLyrics") || !it.isNull("plainLyrics")) }
            .filter { duration == 0 || abs(it.optDouble("duration") * 1000 - duration) <= 5000 }
            .minByOrNull { (if (it.isNull("syncedLyrics")) 10000 else 0) +
                (if (duration == 0) 0.0 else abs(it.optDouble("duration") * 1000 - duration)) } ?: return null
        val lines = parse(hit.optString("syncedLyrics", "")).ifEmpty { plain(hit.optString("plainLyrics", "")) }
        return LyricSheet(lines, listOf(LyricCredit("LRCLIB"))).takeIf { lines.isNotEmpty() }
    }

    internal fun parseProviderStream(body: String): List<LyricSheet> = body.split(Regex("""\r?\n\r?\n""")).mapNotNull { block ->
        val json = block.lineSequence().filter { it.startsWith("data:") }.joinToString("") { it.removePrefix("data:").trim() }
        val event = runCatching { JSONObject(json) }.getOrNull() ?: return@mapNotNull null
        val results = event.optJSONObject("results") ?: return@mapNotNull null
        val raw = results.optString("lyrics")
        val nested = runCatching { JSONObject(raw) }.getOrNull()
        val (name, lines) = when (event.optString("provider")) {
            "golyrics" -> "Better Lyrics" to parseTtml(nested?.optString("ttml") ?: raw)
            "binimum" -> "Binimum" to parseTtml(raw).map {
                if (results.optString("timingType").equals("line", true)) it.copy(parts = emptyList()) else it
            }
            "qq" -> "QQ Music" to parseQrc(nested?.optString("lyrics").orEmpty())
            "kugou" -> "KuGou" to parse(nested?.optString("lyrics").orEmpty())
            "lrclib" -> "LRCLIB" to parse(results.optString("synced")).ifEmpty { plain(results.optString("plain")) }
            else -> return@mapNotNull null
        }
        LyricSheet(lines, listOf(LyricCredit(name))).takeIf { lines.isNotEmpty() }
    }

    private fun betterLyrics(song: Song, title: String, artist: String, duration: Int): LyricSheet? {
        val fields = mapOf("videoId" to song.id, "song" to title, "artist" to artist,
            "duration" to (duration / 1000).toString(), "alwaysFetchMetadata" to "false")
        val form = fields.entries.joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, "UTF-8")}" }
        val body = String(Music.fetch("https://lyrics.aerimusic.app/v2/lyrics", limit = 2_000_000, form = form))
        return best(parseProviderStream(body))
    }

    suspend fun load(song: Song, duration: Int, onCandidate: (LyricSheet) -> Unit = {}): LyricSheet = coroutineScope {
        if (song.local || song.artist.isBlank()) return@coroutineScope LyricSheet(emptyList())
        val key = song.id to (duration / 1000)
        synchronized(cache) { cache[key] }?.let { return@coroutineScope it }
        val title = cleanedTitle(song.title)
        val artist = song.artist.removeSuffix(" - Topic")
        val requests = mutableListOf(
            async(Dispatchers.IO) { runCatching { unison(song, title, artist, duration) } },
            async(Dispatchers.IO) { runCatching { netease(title, artist, duration) } },
            async(Dispatchers.IO) { runCatching { lrclib(title, artist, duration) } },
        )
        var chosen: LyricSheet? = null
        var failure: Throwable? = null
        var answered = false
        fun consider(result: Result<LyricSheet?>) {
            result.onFailure { failure = it }.onSuccess { answer ->
                answered = true
                if (answer != null && answer.lines.isNotEmpty() && (chosen == null || answer.timing > chosen!!.timing)) {
                    chosen = answer
                    onCandidate(answer)
                }
            }
        }
        while (requests.isNotEmpty()) {
            val (request, result) = select {
                requests.forEach { pending -> pending.onAwait { pending to it } }
            }
            requests.remove(request)
            consider(result)
            if (chosen?.timing == 2) {
                requests.forEach { it.cancel() }
                break
            }
        }
        if (chosen?.timing != 2) {
            consider(withContext(Dispatchers.IO) { runCatching { betterLyrics(song, title, artist, duration) } })
        }
        val result = chosen ?: if (!answered && failure != null) throw failure!! else LyricSheet(emptyList())
        android.util.Log.d("VynlLyrics", "timing=${result.timing}, source=${result.credits.firstOrNull()?.name.orEmpty()}, lines=${result.lines.size}, timedParts=${result.lines.sumOf { it.parts.size }}")
        if (result.lines.isNotEmpty()) synchronized(cache) {
            cache[key] = result
            while (cache.size > 12) cache.remove(cache.keys.first())
        }
        result
    }
}
