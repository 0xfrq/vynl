package app.vynl

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.*
import app.vynl.Core.tr
import java.util.concurrent.Executors
import java.util.concurrent.Future
import kotlin.math.roundToInt

class CatalogBrowser(
    private val host: Activity,
    private val connections: Connections,
    private val library: Library,
    private val play: (List<Song>, Int) -> Unit,
    private val options: (Song) -> Unit,
    private val refresh: () -> Unit,
    private val showPlaylist: (PlaylistPage) -> Unit,
    private val playing: () -> Boolean
) {
    private val pages = linkedMapOf<String, CatalogPage>()
    private val stack = mutableListOf<Card>()
    private val positions = mutableMapOf<String, Int>()
    private val hints = Executors.newSingleThreadExecutor()
    private var suggestion: Future<*>? = null
    private var typing: Runnable? = null
    private var request: Future<*>? = null
    private var revision = 0
    private var current = ""
    private var homeParams = ""
    private var category = "all"
    val detail get() = stack.lastOrNull()
    private val width get() = host.resources.configuration.screenWidthDp.coerceIn(280, 720)

    fun detach() {
        revision++
        request?.cancel(true)
        suggestion?.cancel(true)
        typing?.let { Music.main.removeCallbacks(it) }
        typing = null
    }

    fun destroy() {
        detach()
        hints.shutdownNow()
    }

    fun clear() {
        detach()
        pages.clear()
        positions.clear()
        reset()
    }

    fun reset() {
        stack.clear()
        homeParams = ""
        category = "all"
    }

    fun back(): Boolean {
        when {
            stack.isNotEmpty() -> stack.removeAt(stack.lastIndex)
            current.startsWith("home:") && homeParams.isNotEmpty() -> homeParams = ""
            else -> return false
        }
        refresh()
        return true
    }

    private fun open(card: Card) {
        if (card.target.isEmpty() || card.target == detail?.target) return
        if (stack.size == 12) stack.removeAt(0)
        stack.add(card)
        refresh()
    }

    private fun store(key: String, result: CatalogPage) {
        if (pages.size >= 12 && key !in pages) {
            val oldest = pages.keys.first()
            pages.remove(oldest)
            positions.remove(oldest)
        }
        pages[key] = result
    }

    private fun chipRow(body: LinearLayout, items: List<Chip>, choose: (String) -> Unit) = with(host) {
        if (items.isEmpty()) return@with
        val strip = row().apply { inset(12, 1) }
        val scroller = HorizontalScrollView(host).apply { isHorizontalScrollBarEnabled = false; addView(strip) }
        for (item in items) {
            val chip = label(item.title, 14, if (item.selected) DARK else WHITE, item.selected).apply {
                inset(15, 8)
                surface(if (item.selected) GREEN else SURFACE, 12)
            }
            val box = row().apply {
                put(chip, WRAP, WRAP, margin = 4)
                minimumHeight = dp(48)
                isSelected = item.selected
                tap { choose(item.params) }
            }
            strip.put(box, WRAP)
            if (item.selected) scroller.post { scroller.scrollTo((box.left - dp(64)).coerceAtLeast(0), 0) }
        }
        body.put(scroller)
    }

    private fun button(key: String, action: () -> Unit) = host.label(tr(key), 15, GREEN, true, 2).apply {
        inset(16, 12)
        minimumHeight = host.dp(48)
        tap(action)
    }

    private fun external(path: String) {
        val uri = Uri.parse("https://music.youtube.com/$path")
        runCatching { host.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
            .onFailure { Toast.makeText(host, tr("offline"), Toast.LENGTH_SHORT).show() }
    }

    fun home(body: LinearLayout) = display(body, "home:$homeParams")

    fun savedPlaylists() = external("library/playlists")

    fun isPlaylist(card: Card) = card.target.startsWith("VL") || card.target.startsWith("MPRE") ||
        card.target.startsWith("owned-")

    private fun playlist(card: Card, key: String, result: CatalogPage): PlaylistPage {
        val page = if (card.target.startsWith("MPRE")) result.albumArt(card.image) else result
        val songs = page.shelves.firstOrNull { it.songs.isNotEmpty() }?.songs.orEmpty()
        val more: (((PlaylistPage?) -> Unit) -> Unit)? = if (page.continuation.isEmpty()) null else { done ->
            val ticket = revision
            val token = connections.session.takeIf { page.signed }
            request = Music.io.submit {
                val answer = runCatching { Music.catalog("more:" + page.continuation, token) }
                Music.main.post {
                    if (ticket != revision || host.isDestroyed) return@post
                    val next = answer.getOrNull()
                    if (next == null || next.shelves.isEmpty()) done(null)
                    else {
                        val merged = page.append(next)
                        store(key, merged)
                        done(playlist(card, key, merged))
                    }
                }
            }
        }
        return PlaylistPage(card.title, card.byline.ifBlank { tr("youtube") }, card.image, songs, loadMore = more)
    }

    fun collection(body: LinearLayout, card: Card) = with(host) {
        body.put(row().apply {
            inset(8, 6)
            put(icon("back") { back() }, 48, 48)
            put(label(card.title, 20, WHITE, true, 2).apply { inset(8) }, 0, WRAP, 1f)
            put(icon("sync") { reload("collection:" + card.target) }, 48, 48)
        })
        display(body, "collection:" + card.target, card)
    }

    fun newQuery(query: String) {
        category = "all"
        val key = youtubeLink(query) ?: "lookup:all:$query"
        pages.remove(key)
        positions.remove(key)
    }

    fun search(body: LinearLayout, query: String) = with(host) {
        val link = youtubeLink(query)
        if (link == null) {
            val filters = listOf("all", "songs", "albums", "artists", "playlists", "community", "videos")
            chipRow(body, filters.map { Chip(tr(it), it, category == it) }) { category = it; refresh() }
        }
        display(body, link ?: "lookup:$category:$query")
    }

    fun suggest(field: EditText, target: LinearLayout, results: View, submit: () -> Unit) {
        val version = revision
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun afterTextChanged(s: Editable?) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val term = s.toString().trim()
                typing?.let { Music.main.removeCallbacks(it) }
                suggestion?.cancel(true)
                target.removeAllViews()
                results.visibility = View.VISIBLE
                if (term.length !in 2..120 || term.contains("://") || term.startsWith("spotify:")) return
                typing = Runnable {
                    val token = connections.session
                    suggestion = hints.submit {
                        val list = runCatching { Music.catalog("suggest:$term", token).suggestions }.getOrDefault(emptyList())
                        Music.main.post {
                            if (version != revision || field.text.toString().trim() != term || !field.hasFocus()) return@post
                            if (list.isNotEmpty()) results.visibility = View.GONE
                            for (hint in list) target.put(host.row().apply {
                                inset(16, 4)
                                put(host.icon("search", SECONDARY, 20), 34, 44)
                                put(host.label(hint, 16), 0, WRAP, 1f)
                                tap { field.setText(hint); submit() }
                            })
                        }
                    }
                }.also { Music.main.postDelayed(it, 260) }
            }
        })
    }

    private fun reload(key: String) {
        pages.remove(key)
        positions.remove(key)
        refresh()
    }

    private fun display(body: LinearLayout, key: String, card: Card? = null) {
        current = key
        val content = host.column()
        body.put(content)
        val scroller = generateSequence(body.parent) { it.parent }.filterIsInstance<ScrollView>().firstOrNull()
        val version = revision
        fun render(source: CatalogPage) {
            if (card != null && isPlaylist(card) && source.shelves.any { it.songs.isNotEmpty() }) {
                showPlaylist(playlist(card, key, source))
                return
            }
            val page = source
            content.removeAllViews()
            if (key.startsWith("home:")) header(content, page)
            if (card != null && page.shelves.isNotEmpty()) hero(content, card, page)
            if (page.shelves.isEmpty()) {
                val message = if (key.startsWith("home:")) "no-home" else "empty"
                content.put(host.label(tr(message), 15, SECONDARY, lines = 3).apply { inset(16, 16) })
                content.put(button("retry") { reload(key) })
                if (card != null && !card.target.startsWith("owned-")) content.put(button("open-ytm") { external("browse/" + card.target) })
            }
            for ((index, shelf) in page.shelves.withIndex()) {
                shelf(content, shelf)
                if (key == "home:" && index == 0 && !page.signed) {
                    val seed = if (page.library) shelf.songs.firstOrNull() else null
                    radioShelf(content, seed)
                }
            }
            if (page.continuation.isNotEmpty()) {
                val footer = host.column()
                content.put(footer)
                footer.put(button("load-more") {
                    positions[key] = scroller?.scrollY ?: 0
                    fetch(footer, key, page, ::render)
                })
            }
            scroller?.post {
                if (version == revision) {
                    scroller.scrollTo(0, positions[key] ?: 0)
                    scroller.setOnScrollChangeListener { _, _, y, _, _ -> if (version == revision) positions[key] = y }
                }
            }
        }
        val cached = pages[key]
        if (cached != null) render(cached) else fetch(content, key, null, ::render)
    }

    private fun fetch(box: LinearLayout, key: String, before: CatalogPage?, loaded: (CatalogPage) -> Unit) {
        box.removeAllViews()
        box.put(host.label(tr("loading"), 15, SECONDARY).apply { inset(16, 22) })
        val version = revision
        val token = connections.session
        val action = if (before == null) key else
            (if (key.startsWith("lookup:")) "more-search:" else "more:") + before.continuation
        request = Music.io.submit {
            val answer = runCatching {
                val result = when {
                    action.startsWith("search:") -> CatalogPage.tracks(Music.browse(action))
                    action.startsWith("collection:owned-") ->
                        CatalogPage.tracks(connections.playlist(action.removePrefix("collection:owned-")))
                    action == "home:@public" -> Music.catalog("home:")
                    action == "home:" && token != null -> {
                        val home = runCatching { Music.catalog(action, token) }.getOrNull()
                        if (home?.signed == true) home else connections.accountHome()
                    }
                    else -> Music.catalog(action, if (before?.signed == false) null else token)
                }
                before?.append(result) ?: result
            }
            Music.main.post {
                if (version != revision || host.isDestroyed) return@post
                answer.onSuccess { result ->
                    store(key, result)
                    loaded(result)
                    if (before == null && !library.saver && !playing()) {
                        result.shelves.firstNotNullOfOrNull { it.songs.firstOrNull() }?.let { Music.stream(it, false) }
                    }
                }.onFailure {
                    box.removeAllViews()
                    box.put(host.label(tr("offline"), 15, SECONDARY, lines = 3).apply { inset(16, 16) })
                    box.put(button("retry") { fetch(box, key, before, loaded) })
                }
            }
        }
    }

    private fun header(body: LinearLayout, page: CatalogPage) = with(host) {
        val title = if (page.signed || page.library) connections.name else tr("guest-feed")
        body.put(row().apply {
            inset(16)
            put(label(title, 14, SECONDARY).apply {
                tap { if (connections.session == null) connections.connect() else connections.show() }
            }, 0, 48, 1f)
            if (connections.session == null) {
                put(label(tr("login-google"), 13, GREEN, true, 2).apply {
                    gravity = Gravity.CENTER
                    tap { connections.connect() }
                }, 118, 48)
            }
            put(icon("sync", WHITE, 20) { reload(current) }.apply { contentDescription = tr("refresh") }, 44, 48)
        })
        if (page.library || (!page.signed && connections.session != null)) {
            chipRow(body, listOf(Chip(tr("account-home"), "", page.library),
                Chip(tr("discover"), "@public", !page.library),
                Chip(tr("official-home"), "@official", false))) {
                if (it == "@official") external("") else { homeParams = it; refresh() }
            }
            if (page.library) {
                body.put(label(tr("account-home-note"), 13, SECONDARY, lines = 4).apply { inset(16, 8) })
                return@with
            }
        }
        if (page.chips.isNotEmpty() || homeParams.isNotEmpty()) {
            val base = if (!page.signed && connections.session != null) "@public" else ""
            val chips = listOf(Chip(tr("all"), base, homeParams == base)) + page.chips
            chipRow(body, chips) { homeParams = it.ifEmpty { base }; refresh() }
        }
    }

    private fun hero(body: LinearLayout, card: Card, page: CatalogPage) = with(host) {
        val tracks = page.shelves.firstOrNull { it.songs.isNotEmpty() }?.songs.orEmpty()
        body.put(column().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            inset(16, 10)
            if (card.image.isNotEmpty()) put(art(card.art, if (card.artist) 120 else 8, !library.saver), 168, 168)
            if (card.byline.isNotEmpty()) put(label(card.byline, 14, SECONDARY, lines = 3).apply {
                gravity = Gravity.CENTER; inset(8, 12)
            })
            if (tracks.isNotEmpty()) put(label(tr("play-all"), 16, DARK, true).apply {
                gravity = Gravity.CENTER
                surface(GREEN, 24)
                tap { play(tracks, 0) }
            }, 148, 48)
        })
    }

    private fun radioShelf(body: LinearLayout, accountSeed: Song?) {
        val seed = accountSeed ?: library.songs("history").firstOrNull { !it.local } ?: return
        val key = "radio:" + seed.id
        val slot = host.column()
        body.put(slot)
        fun show(page: CatalogPage) {
            val cards = page.shelves.firstOrNull()?.entries.orEmpty()
            if (cards.isNotEmpty()) shelf(slot, Shelf(tr("radio-from") + " " + seed.title, cards, true))
        }
        pages[key]?.let { show(it); return }
        val version = revision
        Music.io.execute {
            val songs = runCatching { Music.browse(key).filterNot { it.id == seed.id }.take(12) }.getOrDefault(emptyList())
            Music.main.post {
                if (version != revision || songs.isEmpty()) return@post
                val page = CatalogPage.tracks(songs)
                store(key, page)
                show(page)
            }
        }
    }

    private fun shelf(body: LinearLayout, shelf: Shelf) = with(host) {
        if (shelf.title.isNotBlank()) body.put(label(shelf.title, 23, WHITE, true, 2).apply {
            // Older devices can lack glyphs for newer emoji at the end of shelf headings.
            val heading = shelf.title.trimEnd()
            val last = heading.offsetByCodePoints(heading.length, -1)
            if (heading.codePointAt(last) in 0x1F000..0x1FAFF && !paint.hasGlyph(heading.substring(last))) {
                text = heading.take(last).trimEnd().ifEmpty { heading }
            }
            setPadding(dp(16), dp(18), dp(16), dp(10))
        })
        var songIndex = 0
        fun entry(card: Card, tile: Boolean, side: Int): View {
            val index = if (card.track == null) -1 else songIndex++
            val view = if (tile) column().apply {
                put(art(card.art, if (card.artist) side else 7), side, side)
                put(label(card.title, 15, WHITE, true, 2).apply { setPadding(0, dp(8), 0, dp(3)) })
                put(label(card.byline, 13, SECONDARY))
            } else row().apply {
                setPadding(dp(16), dp(6), dp(4), dp(6))
                put(art(card.art, if (card.artist) 30 else 5), 52, 52)
                put(column().apply {
                    inset(12)
                    put(label(card.title, 16, WHITE, true))
                    put(label(card.byline, 13, SECONDARY).apply { setPadding(0, dp(3), 0, 0) })
                }, 0, WRAP, 1f)
                if (card.track != null) put(icon("more", SECONDARY, 21) { options(card.track) }, 44, 48)
            }
            view.tap { if (card.track != null) play(shelf.songs, index) else open(card) }
            if (card.track != null) view.setOnLongClickListener { options(card.track); true }
            return view
        }
        if (!shelf.carousel) {
            shelf.entries.forEach { body.put(entry(it, false, 0)) }
        } else {
            val strip = row().apply { gravity = Gravity.TOP }
            if (shelf.rows > 0) {
                for (group in shelf.entries.chunked(shelf.rows)) {
                    val list = column()
                    group.forEach { list.put(entry(it, false, 0)) }
                    strip.put(list, (width * 0.91f).roundToInt().coerceIn(252, 392))
                }
            } else {
                strip.inset(10)
                val size = (width * 0.41f).roundToInt().coerceIn(116, 185)
                shelf.entries.forEach { strip.put(entry(it, true, size), size, WRAP, margin = 6) }
            }
            body.put(HorizontalScrollView(host).apply { isHorizontalScrollBarEnabled = false; addView(strip) })
        }
    }
}
