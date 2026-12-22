package app.vynl

import android.app.*
import android.content.*
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.*
import android.provider.OpenableColumns
import android.text.InputType
import android.view.*
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.*
import app.vynl.Core.tr
import java.util.Locale
import kotlin.math.roundToInt

class MainActivity : Activity(), ServiceConnection {
    private val library by lazy { Library(this) }
    private val connections by lazy { Connections(this, ::select, ::draw) }
    private val imports by lazy { Imports(this, ::select) { navigate("library") } }
    private val tabs = listOf("home", "search", "library")
    private var tab = "home"
    private var filter = "all"
    private var query = ""
    private var focused = false
    private var expanded = false
    private var active = false
    private var bound = false
    private var service: Playback? = null
    private val tasks = Handler(Looper.getMainLooper())
    private lateinit var root: LinearLayout
    private lateinit var page: FrameLayout
    private lateinit var bottom: LinearLayout
    private var search: EditText? = null
    private var currentView: String? = null
    private val widthDp get() = resources.configuration.screenWidthDp.coerceIn(280, 720)
    private val results = mutableMapOf<String, List<Song>>()
    private val progress = mutableSetOf<String>()
    private val errors = mutableSetOf<String>()
    private var timeView: TextView? = null
    private var bar: SeekBar? = null
    private var stripe: ProgressBar? = null
    private var panel: PlayerPanel? = null
    private var panelKey = ""
    private var lastSong: String? = null
    private var lastPage = ""
    private var playerState = ""
    private val tick = object : Runnable {
        override fun run() {
            if (!active) return
            val p = service ?: return
            val ms = p.position
            if (bar?.isPressed != true) {
                timeView?.text = clock(ms)
                bar?.progress = ms
                bar?.secondaryProgress = p.buffered
            }
            stripe?.progress = ms
            panel?.tick(ms)
            if (p.playing) tasks.postDelayed(this, if (expanded) 160 else 750)
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        tab = state?.getString("tab") ?: "home"
        filter = state?.getString("filter") ?: "all"
        query = state?.getString("query") ?: ""
        expanded = state?.getBoolean("expanded") ?: false
        panelKey = state?.getString("panel") ?: ""
        val canvas = FrameLayout(this).apply { setBackgroundColor(BG) }
        root = column()
        page = FrameLayout(this)
        bottom = column()
        root.put(page, MATCH, 0, 1f)
        root.put(bottom)
        canvas.addView(root, FrameLayout.LayoutParams(dp(widthDp), MATCH, Gravity.CENTER_HORIZONTAL))
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            canvas.setOnApplyWindowInsetsListener { view, insets ->
                val safe = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
                insets
            }
        }
        setContentView(canvas)
        draw()
        bound = bindService(Intent(this, Playback::class.java), this, BIND_AUTO_CREATE)
        if (state == null) sharedPlaylist(intent)
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT) { back() }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        sharedPlaylist(intent)
    }

    private fun sharedPlaylist(intent: Intent) {
        if (intent.action != Intent.ACTION_SEND || intent.type != "text/plain") return
        val value = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.take(4096)?.toString() ?: return
        navigate("library")
        imports.prompt(value)
    }

    override fun onSaveInstanceState(state: Bundle) {
        state.putString("tab",tab)
        state.putString("filter",filter)
        state.putString("query",query)
        state.putBoolean("expanded",expanded)
        state.putString("panel",panelKey)
        super.onSaveInstanceState(state)
    }
    override fun onStart() {
        super.onStart()
        active = true
        service?.changed = ::updatePlayer
        updatePlayer()
    }
    override fun onStop() {
        active = false
        service?.changed = null
        tasks.removeCallbacks(tick)
        super.onStop()
    }
    override fun onServiceConnected(name: ComponentName, binder: IBinder) {
        service = (binder as Playback.Link).service
        if (active) service?.changed = ::updatePlayer
        if (service?.song == null && expanded) { expanded = false; panelKey = ""; draw() }
        else updatePlayer()
    }
    override fun onServiceDisconnected(name: ComponentName) {
        service = null
        expanded = false
        panelKey = ""
        draw()
    }
    override fun onDestroy() {
        imports.destroy()
        connections.destroy()
        if (bound) unbindService(this)
        service?.changed = null
        service = null
        super.onDestroy()
    }

    @Deprecated("For Android 12 and older")
    override fun onBackPressed() = back()
    private fun back() {
        when {
            expanded && panelKey.isNotEmpty() -> { panelKey = ""; updatePlayer() }
            expanded -> { expanded = false; draw() }
            tab != "home" || filter != "all" -> navigate("home")
            else -> moveTaskToBack(true)
        }
    }

    private fun navigate(key: String) {
        hideKeyboard()
        tab = key
        filter = "all"
        expanded = false
        panelKey = ""
        focused = key == "search"
        draw()
    }

    private fun draw() {
        if (isDestroyed) return
        page.removeAllViews()
        playerState = ""
        panel = null
        currentView = null
        search = null
        if (!expanded) {
            when (tab) {
                "home" -> home()
                "search" -> searchPage()
                else -> libraryPage()
            }
        }
        updatePlayer()
    }

    private fun updatePlayer() {
        tasks.removeCallbacks(tick)
        val p = service
        val song = p?.song
        if (song?.local == true && panelKey == "lyrics") panelKey = ""
        val where = if (expanded) panelKey.ifEmpty { "player" } else tab
        val state = listOf(where, song?.id, p?.playing, p?.loading, p?.duration, p?.timerActive,
            p?.shuffle, p?.repeatMode, p?.index).joinToString("|")
        if (expanded && p != null && panel?.matches(p, panelKey == "lyrics") == true && panelKey.isNotEmpty()) {
            panel?.update()
            tick.run()
            return
        }
        if (state == playerState) { tick.run(); return }
        playerState = state
        val moved = where != lastPage
        val changed = lastSong != song?.id
        lastPage = where
        lastSong = song?.id
        timeView = null
        bar = null
        stripe = null
        panel = null
        bottom.removeAllViews()
        if (expanded && p != null && song != null) {
            page.removeAllViews()
            if (panelKey.isEmpty()) nowPlaying(p, song, changed)
            else {
                panel = PlayerPanel(this, p, panelKey == "lyrics", ::back) {
                    panelKey = if (panelKey == "lyrics") "queue" else "lyrics"
                    updatePlayer()
                }
                page.addView(panel!!.view)
            }
            if (moved) page.arrive(vertical = 36)
        } else {
            bottom.setBackgroundColor(DARK)
            if (p != null && song != null) mini(p, song)
            val nav = row().apply { inset(4, 4) }
            for (key in tabs) {
                val color = if (key == tab) WHITE else SECONDARY
                nav.put(column().apply {
                    gravity = Gravity.CENTER
                    contentDescription = tr(key)
                    isSelected = key == tab
                    put(icon(key, color, 24), 32, 31)
                    put(label(tr(key), 11, color, true).apply { gravity = Gravity.CENTER }, MATCH, 19)
                    tap { navigate(key) }
                }, 0, WRAP, 1f)
            }
            bottom.put(nav)
            if (changed && song != null) bottom.getChildAt(0)?.arrive(horizontal = 24)
        }
        tick.run()
    }

    private fun scroll(body: LinearLayout) = ScrollView(this).apply {
        isVerticalScrollBarEnabled = false
        addView(body)
    }
    private fun heading(title: String) = label(title, 23, WHITE, true, 2).apply {
        setPadding(dp(16), dp(18), dp(16), dp(12))
    }
    private fun info(key: String) = label(tr(key), 15, SECONDARY, lines = 4).apply { inset(16,18) }
    private fun toast(key: String) = Toast.makeText(this, tr(key), Toast.LENGTH_SHORT).show()
    private fun hideKeyboard() {
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(root.windowToken,0)
        search?.clearFocus()
    }

    private fun header(title: String) = row().apply {
        inset(12,6)
        put(column().apply {
            gravity = Gravity.CENTER
            put(label(connections.name.take(1).ifEmpty { "V" },17,DARK,true).apply {
                gravity = Gravity.CENTER
                surface(GREEN, 32)
            },36,36)
            contentDescription = tr("sync")
            tap { connections.show() }
        },48,48)
        put(label(title,26,WHITE,true).apply { inset(8) },0,WRAP,1f)
        put(icon("settings") { settings() },48,48)
    }

    private fun home() {
        val body = column()
        page.addView(scroll(body))
        val chips = row().apply { inset(12, 5) }
        listOf("all","favorites","history").forEach { key ->
            val selected = filter == key
            val chip = label(tr(key),14,if (selected) DARK else WHITE).apply {
                inset(14, 8)
                surface(if (selected) GREEN else SURFACE, 24)
            }
            chips.put(row().apply {
                put(chip,WRAP,WRAP,margin=3)
                minimumHeight = dp(48)
                minimumWidth = dp(52)
                isSelected = selected
                tap { filter = key; draw() }
            }, WRAP)
        }
        body.put(header(tr("app-name")))
        body.put(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(chips) })
        if (filter != "all") {
            collection(body, filter)
            return
        }
        val history = library.songs("history")
        val songs = results["home:"].orEmpty()
        val grid = (history + library.songs("favorites") + songs).distinctBy { it.id }.take(8)
        val columns = if (widthDp >= 560) 3 else 2
        grid.chunked(columns).forEach { chunk ->
            val pair = row().apply { inset(12) }
            chunk.forEach { song ->
                val item = row().apply {
                    surface(SURFACE, 5)
                    put(art(song, 0), 54, 54)
                    put(label(song.title, 13, WHITE, true, 2).apply { inset(8) }, 0, WRAP, 1f)
                    tap { select(grid, grid.indexOf(song)) }
                }
                pair.put(item,0,WRAP,1f,4)
            }
            repeat(columns - chunk.size) { pair.put(Space(this),0,0,1f,4) }
            body.put(pair)
        }
        if (history.isNotEmpty()) shelf(body, "history", history.take(10))
        remote(body,"home:") { list ->
            val remaining = list.filterNot { it in grid }.ifEmpty { list }
            shelf(body,"discover",remaining.take(10))
            body.put(heading(tr("quick")))
            rows(body, remaining.drop(10).ifEmpty { list }.take(20))
        }
    }

    private fun shelf(body: LinearLayout, key: String, songs: List<Song>) {
        body.put(heading(tr(key)))
        val strip = row().apply { inset(10) }
        val size = (widthDp * 0.405).roundToInt().coerceIn(116,185)
        songs.forEachIndexed { index, song ->
            strip.put(column().apply {
                put(art(song),size,size)
                put(label(song.title,15,WHITE,true).apply { setPadding(0,dp(8),0,dp(3)) })
                put(label(song.artist,13,SECONDARY))
                tap { select(songs,index) }
            },size,WRAP,margin=6)
        }
        body.put(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(strip) })
    }

    private fun remote(body: LinearLayout, action: String, render: (List<Song>) -> Unit) {
        currentView = action
        results[action]?.let {
            if (it.isEmpty() && action == "home:") {
                body.put(info("no-home"))
                body.put(actionRow("retry") { results.remove(action); draw() })
                body.put(actionRow("search") { navigate("search") })
                body.put(actionRow("local") { openFiles() })
            } else if (it.isEmpty()) body.put(info("empty")) else render(it)
            return
        }
        if (action in errors) {
            body.put(info("offline"))
            body.put(actionRow("retry") { errors.remove(action); draw() })
            return
        }
        body.put(info("loading"))
        if (!progress.add(action)) return
        Music.io.execute {
            val answer = runCatching { Music.browse(action) }
            Music.main.post {
                progress.remove(action)
                if (isDestroyed) return@post
                answer.onSuccess { rows ->
                    if (action == "home:" || action == "search:$query") results[action] = rows
                    if (currentView == action && !library.saver && service?.playing != true) {
                        rows.firstOrNull()?.let { Music.stream(it, false) }
                    }
                }.onFailure { errors.add(action) }
                if (currentView == action && !expanded) draw()
            }
        }
    }

    private fun searchPage() {
        val body = column()
        page.addView(body)
        body.put(header(tr("search")))
        val line = row().apply { inset(14,5) }
        val field = EditText(this).apply {
            setSingleLine()
            setText(query)
            setSelection(query.length)
            hint = tr("search-hint")
            contentDescription = tr("search")
            setTextColor(DARK)
            setHintTextColor(0xFF595959.toInt())
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            background = null
            textSize = 16f
        }
        search = field
        fun submit() {
            hideKeyboard()
            val input = field.text.toString().trim()
            if ((input.contains("open.spotify.com/") || input.startsWith("spotify:playlist:")) &&
                SpotifyImport.id(input) != null) {
                imports.prompt(input)
                return
            }
            results.remove("search:$query")
            query = field.text.toString().trim()
            errors.remove("search:$query")
            draw()
        }
        field.setOnEditorActionListener { _, action, event ->
            if (action == EditorInfo.IME_ACTION_SEARCH ||
                (event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)) {
                submit(); true
            } else false
        }
        line.put(row().apply {
            surface(WHITE, 5)
            put(icon("search", DARK) { submit() },48,48)
            put(field,0,52,1f)
            put(icon("clear", DARK, 20) { field.text.clear(); focused = true; submit() },48,48)
        })
        body.put(line)
        if (focused) {
            focused = false
            field.requestFocus()
            field.post { getSystemService(InputMethodManager::class.java).showSoftInput(field, InputMethodManager.SHOW_IMPLICIT) }
        }
        val list = column()
        body.put(scroll(list), MATCH,0,1f)
        if (query.isEmpty()) collection(list,"history")
        else remote(list,"search:$query") { rows(list,it) }
    }

    private fun libraryPage() {
        val body = column()
        page.addView(scroll(body))
        body.put(header(tr("library")))
        imports.render(body)
        body.put(row().apply {
            inset(16, 8)
            put(icon("sync", GREEN, 24), 42, 48)
            put(column().apply {
                inset(10)
                put(label(tr("sync"), 17, WHITE, true, 2))
                put(label(connections.name.ifEmpty { tr("services") }, 13, SECONDARY, lines = 2))
            },0,WRAP,1f)
            tap { connections.show() }
        })
        if (connections.name.isNotEmpty()) body.put(actionRow("open-playlists") { connections.library() })
        body.put(actionRow("local") { openFiles() })
        collection(body,"favorites")
        collection(body,"history")
    }

    private fun collection(body: LinearLayout, key: String) {
        val songs = library.songs(key)
        body.put(heading(tr(key)))
        if (songs.isEmpty()) body.put(info(if (key == "favorites") "empty-liked" else "empty-history"))
        else rows(body,songs)
    }

    private fun rows(body: LinearLayout, songs: List<Song>) {
        songs.forEachIndexed { index, song ->
            val entry = row().apply {
                setPadding(dp(16),dp(6),dp(4),dp(6))
                put(art(song),52,52)
                put(songText(song, service?.song == song), 0,WRAP,1f)
                put(icon("more",SECONDARY,21) { options(song) },48,48)
                tap { select(songs,index) }
                setOnLongClickListener { options(song); true }
            }
            body.put(entry)
        }
    }

    private fun songText(song: Song, selected: Boolean) = column().apply {
        inset(12)
        put(label(song.title,16,if (selected) GREEN else WHITE,true))
        put(label(song.artist,13,SECONDARY).apply { setPadding(0,dp(3),0,0) })
    }

    private fun select(songs: List<Song>, index: Int) {
        hideKeyboard()
        service?.play(songs,index)
    }

    private fun mini(p: Playback, song: Song) {
        val holder = column().apply { inset(8, 3) }
        val panel = column().apply { surface(0xFF303030.toInt(),7) }
        val line = row().apply {
            inset(7,5)
            put(art(song) { panel.surface(it.shade(),7) },42,42)
            put(songText(song,false),0,WRAP,1f)
            put(likeButton(song),48,48)
            put(icon(if (p.playing || p.loading) "pause" else "play", WHITE, 27) { p.toggle() },48,48)
            tap { hideKeyboard(); expanded = true; updatePlayer() }
            var start = 0f
            var x = 0f
            setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { start = event.rawY; x = event.rawX }
                    MotionEvent.ACTION_UP -> when {
                        kotlin.math.abs(x - event.rawX) > dp(52) -> {
                            p.step(if (event.rawX < x) 1 else -1)
                            return@setOnTouchListener true
                        }
                        start - event.rawY > dp(32) -> { performClick(); return@setOnTouchListener true }
                    }
                }
                false
            }
        }
        panel.put(line)
        stripe = ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal).apply {
            max = p.duration.coerceAtLeast(1)
            progressTintList = android.content.res.ColorStateList.valueOf(WHITE)
        }
        panel.put(stripe!!,MATCH,3)
        holder.put(panel)
        bottom.put(holder)
    }

    private fun likeKey(song: Song) = if (library.songs("favorites").any { it.id == song.id }) "unlike" else "like"
    private fun likeButton(song: Song): View {
        val key = likeKey(song)
        return icon(key, if (key=="like") WHITE else GREEN,25) {
            library.toggle(song)
            playerState = ""
            if (expanded) updatePlayer() else draw()
        }
    }

    private fun nowPlaying(p: Playback, song: Song, changed: Boolean) {
        val body = column().apply { gravity = Gravity.CENTER_HORIZONTAL; inset(14,4) }
        val screen = scroll(body).apply { isFillViewport = true; setBackgroundColor(BG) }
        page.addView(screen)
        body.put(row().apply {
            put(icon("back") { back() },48,48)
            put(label(tr(if (p.loading) "loading" else "now"),14,WHITE,true).apply { gravity = Gravity.CENTER },0,48,1f)
            put(icon("more") { options(song) },48,48)
        })
        val side = minOf(widthDp - 48, (resources.configuration.screenHeightDp * 0.437).toInt().coerceAtLeast(160), 440)
        body.put(Space(this),MATCH,12,1f)
        val cover = art(song,7,large = !library.saver) { bitmap ->
            screen.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(bitmap.shade(),bitmap.shade(),DARK))
        }
        cover.swipeTracks(p, ::back)
        if (changed) cover.arrive(horizontal = 48)
        body.put(cover,side,side)
        body.put(Space(this),MATCH,20,1f)
        body.put(row().apply {
            inset(9)
            put(column().apply {
                put(label(song.title,25,WHITE,true,2))
                put(label(song.artist,17,0xFFDEDEDE.toInt()).apply { inset(0,5) })
            },0,WRAP,1f)
            put(likeButton(song),48,48)
        })
        bar = SeekBar(this).apply {
            contentDescription = tr("seek")
            max = p.duration.coerceAtLeast(1)
            isEnabled = p.duration > 0
            progress = p.position
            progressTintList = android.content.res.ColorStateList.valueOf(WHITE)
            thumbTintList = android.content.res.ColorStateList.valueOf(WHITE)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(v: SeekBar) {}
                override fun onStopTrackingTouch(v: SeekBar) = p.seek(v.progress)
                override fun onProgressChanged(v: SeekBar, value: Int, fromUser: Boolean) {
                    if (fromUser) timeView?.text = clock(value)
                }
            })
        }
        body.put(bar!!,MATCH,48)
        timeView = label(clock(p.position),12,SECONDARY)
        body.put(row().apply {
            inset(12)
            put(timeView!!,0,WRAP,1f)
            put(label(clock(p.duration),12,SECONDARY),WRAP)
        })
        val playSize = if (widthDp >= 340) 68 else 52
        val mode = listOf("repeat-off","repeat-one","repeat-all")[p.repeatMode]
        body.put(row().apply {
            inset(0,10)
            put(icon("shuffle", if (p.shuffle) GREEN else WHITE) { p.shuffle = !p.shuffle; updatePlayer() },0,52,1f)
            put(icon("previous",WHITE,33) { p.step(-1) },0,52,1f)
            put(icon(if (p.playing || p.loading) "pause" else "play",DARK,34) { p.toggle() }
                .apply { surface(WHITE,48) },playSize,playSize)
            put(icon("next",WHITE,33) { p.step(1) },0,52,1f)
            put(icon(mode, if (p.repeatMode == 0) WHITE else GREEN) {
                p.repeatMode = (p.repeatMode+1)%3
                updatePlayer()
            },0,52,1f)
        })
        body.put(row().apply {
            put(icon("timer",if (p.timerActive) GREEN else SECONDARY,22) { sleep(p) },48,48)
            if (!song.local) put(icon("lyrics", WHITE, 22) { panelKey = "lyrics"; updatePlayer() }, 48,48)
            put(Space(this@MainActivity),0,1,1f)
            if (!song.local) put(icon("share",WHITE,22) { share(song) },48,48)
            put(icon("queue") { panelKey = "queue"; updatePlayer() },48,48)
        })
        if (!song.local) body.put(row().apply {
            surface(0xFF303030.toInt(), 9)
            inset(16, 14)
            put(label(tr("lyrics"), 19, WHITE, true), 0, 32, 1f)
            put(icon("back", WHITE, 20).apply { rotation = 180f }, 28, 28)
            tap { panelKey = "lyrics"; updatePlayer() }
        }, MATCH, WRAP, margin = 8)
    }

    private fun clock(ms: Int) = String.format(Locale.ROOT,"%d:%02d",ms / 60000,ms / 1000 % 60)

    private fun actionRow(key: String, action: () -> Unit) = label(tr(key),16,WHITE,true,2).apply {
        inset(16,12)
        minimumHeight = dp(52)
        tap(action)
    }

    private fun options(song: Song) {
        val like = likeKey(song)
        val choices = mutableListOf(like,"play-next","add-queue")
        if (!song.local) choices.addAll(listOf("radio","share"))
        AlertDialog.Builder(this).setTitle(song.title)
            .setItems(choices.map(::tr).toTypedArray()) { _, index ->
                when (choices[index]) {
                    like -> { library.toggle(song); draw() }
                    "play-next" -> { service?.append(song,true); toast("queued") }
                    "add-queue" -> { service?.append(song); toast("queued") }
                    "radio" -> radio(song)
                    "share" -> share(song)
                }
            }.show()
    }

    private fun radio(song: Song) {
        toast("loading")
        Music.io.execute {
            val songs = runCatching { Music.browse("radio:" + song.id) }.getOrDefault(emptyList())
            Music.main.post {
                if (!active) return@post
                if (songs.isEmpty()) toast("empty")
                else select((listOf(song) + songs).distinctBy { it.id },0)
            }
        }
    }

    private fun share(song: Song) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, "https://music.youtube.com/watch?v=" + song.id)
        startActivity(Intent.createChooser(send,tr("share")))
    }

    private fun settings() {
        val body = column()
        val toggle = Switch(this).apply {
            text = tr("saver")
            isChecked = library.saver
            inset(16,8)
            minimumHeight = dp(52)
            setOnCheckedChangeListener { _, on -> library.saver = on; service?.queueChanged() }
        }
        body.put(toggle)
        body.put(info("saver-detail"))
        val dialog = AlertDialog.Builder(this).setTitle(tr("settings")).setView(scroll(body))
            .setPositiveButton(tr("close"),null).create()
        body.put(actionRow("sync") { dialog.dismiss(); connections.show() })
        body.put(actionRow("history-clear") {
            library.save("history",emptyList())
            dialog.dismiss()
            toast("cleared")
            draw()
        })
        dialog.show()
    }
    private fun sleep(p: Playback) {
        val choices = listOf(15,30,45,60,0)
        val labels = choices.map { if (it == 0) tr("timer-off") else it.toString() + " " + tr("minutes") }
        AlertDialog.Builder(this).setTitle(tr("timer")).setItems(labels.toTypedArray()) { _, i ->
            p.sleep(choices[i])
            toast(if (choices[i] == 0) "timer-canceled" else "timer-set")
            updatePlayer()
        }.show()
    }

    private fun openFiles() {
        val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("audio/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true)
        startActivityForResult(pick,100)
    }

    @Deprecated("Platform document picker")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        if (requestCode == Imports.PICK) {
            if (resultCode == RESULT_OK) data?.data?.let(imports::openFile)
            return
        }
        if (requestCode == GOOGLE_REQUEST) {
            if (resultCode == RESULT_OK) connections.result(data)
            return
        }
        if (requestCode != 100 || resultCode != RESULT_OK || data == null) return
        val uris = mutableListOf<Uri>()
        data.data?.let { uris.add(it) }
        data.clipData?.let { clip -> repeat(minOf(clip.itemCount,100)) { uris.add(clip.getItemAt(it).uri) } }
        Music.io.execute {
            val songs = uris.distinct().filter { it.scheme == "content" }.mapNotNull { uri ->
                runCatching {
                    contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    val name = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use {
                        if (it.moveToFirst()) it.getString(0) else null
                    } ?: uri.lastPathSegment.orEmpty()
                    Song(uri.toString(),name.substringBeforeLast('.'),tr("device"),"")
                }.getOrNull()
            }
            Music.main.post {
                if (isDestroyed) return@post
                if (songs.isEmpty()) toast("error") else select(songs,0)
            }
        }
    }
}
