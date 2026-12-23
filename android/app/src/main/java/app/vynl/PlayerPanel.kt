package app.vynl

import android.app.Activity
import android.app.AlertDialog
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.view.*
import android.widget.*
import app.vynl.Core.tr
import kotlin.math.abs

class PlayerPanel(
    private val host: Activity,
    private val p: Playback,
    val lyrics: Boolean,
    private val close: () -> Unit,
    private val switch: () -> Unit
) {
    val view = host.column()
    private val track = requireNotNull(p.song)
    private val mode = host.row()
    private val bars = PlayingBars(host)
    private val progress = ProgressBar(host, null, android.R.attr.progressBarStyleHorizontal)
    private var follow: ((Int) -> Unit)? = null
    private var queueView: ListView? = null
    private var displayed = p.queue
    private val at = p.index
    private var loaded = false
    private var state = ""

    init {
        with(host) {
            view.setBackgroundColor(BG)
            view.put(row().apply {
                inset(8, 4)
                put(icon("back") { close() }, 48, 48)
                put(label(tr(if (lyrics) "lyrics" else "queue"), 17, WHITE, true)
                    .apply { gravity = Gravity.CENTER }, 0, 48, 1f)
                if (!track.local) put(icon(if (lyrics) "queue" else "lyrics") { switch() }, 48, 48)
                else put(Space(host), 48, 48)
            })
            view.put(row().apply {
                inset(18, 10)
                put(art(track, 5, immediate = true) { bitmap ->
                    view.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                        intArrayOf(bitmap.shade(), if (lyrics) bitmap.shade() else BG, DARK))
                }, 58, 58)
                put(column().apply {
                    inset(14)
                    put(label(tr("now"), 12, WHITE, true))
                    put(label(track.title, 18, GREEN, true).apply { inset(0, 3) })
                    put(label(track.artist, 14, WHITE))
                }, 0, WRAP, 1f)
                put(bars, 19, 20)
                tap { close() }
            })
            if (lyrics) buildLyrics() else buildQueue()
            progress.progressTintList = android.content.res.ColorStateList.valueOf(WHITE)
            view.put(progress, MATCH, 4)
            view.put(mode)
            update()
        }
    }

    fun matches(player: Playback, showLyrics: Boolean) =
        p === player && track == player.song && lyrics == showLyrics && at == player.index

    fun update() = with(host) {
        bars.running = p.playing
        if (!lyrics && displayed !== p.queue) {
            displayed = p.queue
            val list = queueView!!
            val pos = list.firstVisiblePosition
            val top = list.getChildAt(0)?.top ?: 0
            view.removeView(list)
            buildQueue()
            queueView?.setSelectionFromTop(pos, top)
        }
        if (lyrics && !loaded && !p.loading) requestLyrics()
        val key = if (p.playing || p.loading) "pause" else "play"
        if (key != state) {
            state = key
            mode.removeAllViews()
            mode.inset(20, 9)
            mode.put(icon("previous", WHITE, 29) { p.step(-1) }, 0, 52, 1f)
            mode.put(icon(key, DARK, 26) { p.toggle() }.apply { surface(WHITE, 28) }, 54, 54)
            mode.put(icon("next", WHITE, 29) { p.step(1) }, 0, 52, 1f)
        }
    }

    fun tick(ms: Int) {
        progress.max = p.duration.coerceAtLeast(1)
        progress.progress = ms
        follow?.invoke(ms)
    }

    private fun buildQueue() = with(host) {
        val songs = p.queue
        val list = ListView(host).apply {
            divider = null
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            setPadding(0, 0, 0, dp(16))
        }
        queueView = list
        val upcoming = songs.lastIndex - at
        val history = if (at == 0) 0 else at + 1
        list.adapter = object : BaseAdapter() {
            override fun getCount() = maxOf(upcoming, 1) + 1 + history
            override fun getItem(position: Int) = position
            override fun getItemId(position: Int) = position.toLong()
            private fun index(row: Int): Int = when {
                row in 1..upcoming -> at + row
                row > maxOf(upcoming, 1) + 1 -> at - (row - maxOf(upcoming, 1) - 1)
                else -> -1
            }
            override fun getView(position: Int, recycled: View?, parent: ViewGroup): View {
                if (position == 0) return row().apply {
                    inset(16, 5)
                    put(label(tr("next-up"), 21, WHITE, true), 0, 48, 1f)
                    if (upcoming > 0) put(label(tr("clear"), 14, WHITE, true).apply {
                        inset(12)
                        tap { if (songs === p.queue) p.clearUpcoming() }
                    }, WRAP, 48)
                }
                if (upcoming == 0 && position == 1) return label(tr("queue-empty"), 15, SECONDARY, lines = 3)
                    .apply { inset(18, 22) }
                val i = index(position)
                if (i < 0) return label(tr("played"), 20, WHITE, true).apply { inset(16, 16) }
                val item = songs[i]
                return row().apply {
                    inset(if (i > at) 4 else 16, 7)
                    if (i > at) put(icon("remove", SECONDARY, 20) {
                        if (songs === p.queue) p.editUpcoming(i, null)
                    }, 48, 48)
                    put(art(item), 46, 46)
                    put(column().apply {
                        inset(10)
                        put(label(item.title, 15, WHITE, true))
                        put(label(item.artist, 13, SECONDARY).apply { inset(0, 3) })
                    }, 0, WRAP, 1f)
                    if (i > at) {
                        val handle = icon("reorder", SECONDARY) {
                            val actions = mutableListOf<Pair<String, Int>>()
                            if (i > at + 1) actions.add("move-up" to i - 1)
                            if (i < songs.lastIndex) actions.add("move-down" to i + 1)
                            AlertDialog.Builder(host).setTitle(item.title)
                                .setItems(actions.map { tr(it.first) }.toTypedArray()) { _, n ->
                                    if (songs === p.queue) p.editUpcoming(i, actions[n].second)
                                }.show()
                        }
                        if (upcoming > 1) {
                            val line = this
                            var y = 0f
                            handle.setOnTouchListener { v, e ->
                                when (e.actionMasked) {
                                    MotionEvent.ACTION_DOWN -> {
                                        y = e.rawY
                                        list.requestDisallowInterceptTouchEvent(true)
                                        line.translationZ = dp(5).toFloat()
                                        line.setBackgroundColor(SURFACE)
                                    }
                                    MotionEvent.ACTION_MOVE -> line.translationY = e.rawY - y
                                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                                        list.requestDisallowInterceptTouchEvent(false)
                                        line.setBackgroundColor(0)
                                        line.translationZ = 0f
                                        line.translationY = 0f
                                        if (e.actionMasked == MotionEvent.ACTION_UP && songs === p.queue) {
                                            if (abs(e.rawY - y) < dp(6)) v.performClick()
                                            else {
                                                val dest = (position + Math.round((e.rawY - y) / line.height.coerceAtLeast(1)))
                                                    .coerceIn(1, upcoming)
                                                p.editUpcoming(i, index(dest))
                                            }
                                        }
                                    }
                                }
                                true
                            }
                            put(handle, 48, 48)
                        }
                    }
                    tap { if (p.queue === songs) p.play(songs, i) }
                }
            }
        }
        view.addView(list, 2, LinearLayout.LayoutParams(MATCH, 0, 1f))
    }

    private lateinit var linesBox: LinearLayout
    private lateinit var viewport: ScrollView
    private var manualUntil = 0L

    private fun buildLyrics() = with(host) {
        linesBox = column().apply {
            inset(22, 24)
            put(label(tr("loading"), 18, WHITE, true))
        }
        viewport = ScrollView(host).apply {
            isVerticalScrollBarEnabled = false
            isVerticalFadingEdgeEnabled = true
            setFadingEdgeLength(dp(24))
            addView(linesBox)
            setOnTouchListener { _, e ->
                if (e.actionMasked == MotionEvent.ACTION_MOVE) manualUntil = SystemClock.elapsedRealtime() + 4500
                false
            }
        }
        view.put(viewport, MATCH, 0, 1f)
    }

    private fun requestLyrics() {
        loaded = true
        val duration = p.duration
        Music.io.execute {
            val answer = runCatching { kotlinx.coroutines.runBlocking { Lyrics.load(track, duration) } }
            Music.main.post {
                if (host.isDestroyed || !view.isAttachedToWindow) return@post
                linesBox.removeAllViews()
                val sheet = answer.getOrDefault(LyricSheet(emptyList()))
                val lines = sheet.lines
                with(host) {
                    if (lines.isEmpty()) {
                        linesBox.put(label(tr(if (answer.isFailure) "offline" else "no-lyrics"), 18, WHITE, true, 4))
                        linesBox.put(label(tr("retry"), 16, GREEN, true).apply {
                            inset(0, 18)
                            tap { text = tr("loading"); isEnabled = false; requestLyrics() }
                        })
                        return@post
                    }
                    val synced = lines.first().ms >= 0
                    val texts = lines.map { line ->
                        label(line.text, 26, WHITE, true, 12).apply {
                            inset(0, 11)
                            minimumHeight = dp(52)
                            if (synced) {
                                alpha = 0.66f
                                tap { manualUntil = 0; p.seek(line.ms) }
                            }
                            linesBox.put(this)
                        }
                    }
                    for (credit in sheet.credits) {
                        linesBox.put(label(credit.name, 13, SECONDARY, true).apply {
                            inset(0, 12)
                            credit.url?.let { url ->
                                tap { host.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))) }
                            }
                        })
                    }
                    if (!synced) return@post
                    var last = -1
                    var scrolled = -1
                    follow = { ms ->
                        val i = lines.indexOfLast { it.ms <= ms }
                        if (i != last) {
                            texts.getOrNull(last)?.apply {
                                animate().alpha(0.66f).translationX(0f).setDuration(190).start()
                            }
                            texts.getOrNull(i)?.apply {
                                animate().alpha(1f).translationX(dp(4).toFloat()).setDuration(150).start()
                            }
                            last = i
                        }
                        if (manualUntil > SystemClock.elapsedRealtime()) scrolled = -2
                        else if (i != scrolled) {
                            viewport.post {
                                val y = texts.getOrNull(i)?.top ?: 0
                                viewport.smoothScrollTo(0, (y - viewport.height / 3).coerceAtLeast(0))
                            }
                            scrolled = i
                        }
                    }
                    follow?.invoke(p.position)
                }
            }
        }
    }
}
