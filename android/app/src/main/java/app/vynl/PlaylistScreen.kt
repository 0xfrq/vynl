package app.vynl

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.*
import android.view.inputmethod.InputMethodManager
import android.widget.*
import app.vynl.Core.tr

class PlaylistPage(
    val title: String,
    val owner: String,
    val image: String,
    val tracks: List<Song>,
    val find: ((Int) -> Unit)? = null,
    val retry: (() -> Unit)? = null,
    val remove: (() -> Unit)? = null,
    val loadMore: ((callback: (PlaylistPage?) -> Unit) -> Unit)? = null
) {
    var query = ""
    var first = 0
    var offset = 0
    var shuffle = false
    fun missing(index: Int) = tracks[index].id.startsWith("source-")
    val playable = tracks.filterNot { it.id.startsWith("source-") }
    val positions = IntArray(tracks.size)
    init {
        var index = 0
        tracks.indices.forEach { positions[it] = if (missing(it)) -1 else index++ }
    }

    fun visible() = tracks.indices.filter {
        val item = tracks[it]
        query.isBlank() || item.title.contains(query, true) || item.artist.contains(query, true)
    }
}

class PlaylistScreen(
    private val host: Activity,
    private val page: PlaylistPage,
    private val back: () -> Unit,
    private val play: (List<Song>, Int, Boolean) -> Unit,
    private val options: (Song) -> Unit,
    private val current: () -> String?,
    private val replace: (PlaylistPage) -> Unit
) {
    private val list = ListView(host)
    private val header = host.column()
    private val top = host.row()
    private val toolbarTitle = host.label(page.title, 16, WHITE, true)
    private val input = EditText(host)
    private val toggle = host.row()
    private var visible = page.visible()
    private var color = SURFACE

    fun build(): View = with(host) {
        val root = column()
        root.setBackgroundColor(BG)
        list.apply {
            divider = null
            isVerticalScrollBarEnabled = false
            addHeaderView(header, null, false)
        }
        top.apply {
            inset(6)
            put(icon("back", WHITE, 25) { close() }.apply { rotation = 90f }, 48, 48)
            toolbarTitle.alpha = 0f
            put(toolbarTitle, 0, 48, 1f)
            put(icon("search", WHITE, 22) { search() }, 48, 48)
        }
        root.put(top, MATCH, 52)
        root.put(list, MATCH, 0, 1f)
        header.gravity = Gravity.CENTER_HORIZONTAL
        header.inset(16, 0)
        header.put(Space(host), MATCH, 8)
        artwork()
        header.put(label(page.title, 27, WHITE, true, 3).apply {
            setPadding(0, dp(18), 0, dp(5))
        })
        header.put(row().apply {
            put(label("V", 12, DARK, true).apply {
                gravity = Gravity.CENTER
                surface(GREEN, 16)
            }, 22, 22)
            put(label(page.owner, 14, WHITE, true).apply { inset(8) }, 0, 28, 1f)
        })
        val count = if (page.playable.size == page.tracks.size) "${page.tracks.size}"
            else "${page.playable.size}/${page.tracks.size}"
        header.put(row().apply {
            val summary = count + " " + tr("import-songs") + if (page.loadMore != null) " +" else ""
            put(label(summary, 14, SECONDARY, lines = 2), 0, WRAP, 1f)
            if (page.remove != null) put(icon("more", SECONDARY, 20) { menu() }, 44, 48)
            put(toggle, 48, 48)
            shuffleButton()
            put(icon("play", DARK, 28) {
                if (page.playable.isNotEmpty()) {
                    val start = if (page.shuffle) page.playable.indices.random() else 0
                    play(page.playable, start, page.shuffle)
                }
            }.apply { surface(GREEN, 29); isEnabled = page.playable.isNotEmpty() }, 54, 54)
        }, MATCH, 68)
        if (page.playable.size < page.tracks.size && page.retry != null) {
            header.put(label(tr("import-matched") + " " + count + "  ·  " + tr("retry"), 14, GREEN, true, 2).apply {
                minimumHeight = dp(44)
                tap { page.retry.invoke() }
            })
        }
        addSearch()
        header.put(Space(host), MATCH, 6)
        if (page.loadMore != null) {
            val footer = label(tr("load-more"), 16, GREEN, true).apply {
                gravity = Gravity.CENTER
                minimumHeight = dp(60)
                tap {
                    isEnabled = false
                    text = tr("loading")
                    page.loadMore.invoke { more ->
                        if (isAttachedToWindow) {
                            if (more != null) replace(more)
                            else { text = tr("retry"); isEnabled = true }
                        }
                    }
                }
            }
            list.addFooterView(footer, null, false)
        }
        list.adapter = rows
        list.setSelectionFromTop(page.first, page.offset)
        list.setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScrollStateChanged(v: AbsListView, state: Int) {}
            override fun onScroll(v: AbsListView, first: Int, count: Int, total: Int) {
                val y = v.getChildAt(0)?.top ?: return
                page.first = first
                page.offset = y
                val alpha = if (first > 0) 1f else ((-y - dp(156)) / dp(60).toFloat()).coerceIn(0f, 1f)
                toolbarTitle.alpha = alpha
            }
        })
        root
    }

    private fun artwork() = with(host) {
        val side = (resources.configuration.screenWidthDp * 0.54f).toInt().coerceIn(140, 228)
        val images = page.playable.filter { it.art.isNotEmpty() }.distinctBy { it.art }.take(4)
        fun tint(bitmap: Bitmap) {
            val base = bitmap.shade()
            val hsv = FloatArray(3)
            android.graphics.Color.colorToHSV(base, hsv)
            hsv[1] = (hsv[1] * 1.65f).coerceAtMost(0.85f)
            hsv[2] = (hsv[2] * 1.5f).coerceIn(0.26f, 0.54f)
            color = android.graphics.Color.HSVToColor(hsv)
            top.setBackgroundColor(color)
            header.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(color, BG))
        }
        top.setBackgroundColor(SURFACE)
        header.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(SURFACE, BG))
        val sleeve = column().apply {
            surface(SURFACE, 6)
            elevation = dp(8).toFloat()
        }
        if (images.size == 4 && page.image.isBlank()) {
            for ((line, pair) in images.chunked(2).withIndex()) {
                sleeve.put(row().apply {
                    for ((col, song) in pair.withIndex()) put(art(song, 0) {
                        if (line == 0 && col == 0) tint(it)
                    }, 0, MATCH, 1f)
                }, MATCH, 0, 1f)
            }
        } else {
            val cover = page.image.ifBlank { images.firstOrNull()?.art.orEmpty() }
            sleeve.put(art(Song("", page.title, "", cover), 6, !Library(host).saver, true, ::tint), MATCH, MATCH)
        }
        header.put(sleeve, side, side)
    }

    private fun shuffleButton(): Unit = with(host) {
        toggle.removeAllViews()
        toggle.put(icon("shuffle", if (page.shuffle) GREEN else SECONDARY, 22) {
            page.shuffle = !page.shuffle
            shuffleButton()
        }.apply { isSelected = page.shuffle }, 48, 48)
    }

    private fun menu() {
        val choices = mutableListOf<Pair<String, () -> Unit>>()
        if (page.playable.size < page.tracks.size && page.retry != null) choices.add("retry" to page.retry)
        page.remove?.let { choices.add("remove" to it) }
        android.app.AlertDialog.Builder(host).setTitle(page.title).setItems(
            choices.map { tr(it.first) }.toTypedArray()) { _, i -> choices[i].second() }.show()
    }

    private fun addSearch() = with(host) {
        input.apply {
            hint = tr("find-in-playlist")
            setSingleLine()
            setTextColor(WHITE)
            setHintTextColor(SECONDARY)
            surface(SURFACE, 6)
            inset(12)
            setText(page.query)
            visibility = if (page.query.isBlank()) View.GONE else View.VISIBLE
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    page.query = s.toString().trim()
                    visible = page.visible()
                    rows.notifyDataSetChanged()
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        header.put(input, MATCH, 44)
    }

    private fun search() {
        if (input.visibility == View.VISIBLE) {
            hideSearch()
            return
        }
        input.visibility = View.VISIBLE
        list.setSelectionFromTop(0, -host.dp(188))
        input.requestFocus()
        input.post { host.getSystemService(InputMethodManager::class.java).showSoftInput(input, InputMethodManager.SHOW_IMPLICIT) }
    }

    private fun hideSearch() {
        input.text.clear()
        input.visibility = View.GONE
        host.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(input.windowToken, 0)
    }

    private fun close() { if (input.visibility == View.VISIBLE) hideSearch() else back() }

    private val rows = object : BaseAdapter() {
        override fun getCount() = visible.size
        override fun getItem(position: Int) = page.tracks[visible[position]]
        override fun getItemId(position: Int) = visible[position].toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View = with(host) {
            val index = visible[position]
            val song = getItem(position)
            val missing = page.missing(index)
            val selected = current() == song.id
            val entry = convertView as? LinearLayout ?: row()
            entry.removeAllViews()
            entry.setOnLongClickListener(null)
            entry.isLongClickable = false
            entry.setPadding(dp(16), dp(6), dp(4), dp(6))
            if (missing) entry.put(icon("search", SECONDARY, 20).apply { surface(SURFACE, 5) }, 48, 48)
            else entry.put(art(song, 4), 48, 48)
            entry.put(column().apply {
                inset(12)
                put(label(song.title, 16, if (selected) GREEN else WHITE, true))
                put(label(song.artist, 13, SECONDARY).apply { setPadding(0, dp(3), 0, 0) })
            }, 0, WRAP, 1f)
            if (missing) {
                entry.put(label(tr("import-find"), 12, GREEN, true, 2).apply { inset(6) }, 84, 48)
                entry.tap { page.find?.invoke(index) }
            } else {
                entry.put(icon("more", SECONDARY, 20) { options(song) }, 48, 48)
                entry.tap { play(page.playable, page.positions[index], page.shuffle) }
                entry.setOnLongClickListener { options(song); true }
            }
            entry
        }
    }
}
