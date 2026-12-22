package app.vynl

import android.app.Activity
import android.app.Instrumentation
import android.content.*
import android.os.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.graphics.Bitmap
import android.graphics.Canvas
import java.io.File

// Use -Pbenchmark so that listening history and account settings stay separate.
class Timing : Instrumentation() {
    private var query = "Coldplay"
    private var panels = false
    private var importPreview = false
    private var artwork = false
    private var catalog = false
    private var playlist = false
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        query = arguments?.getString("query") ?: query
        panels = arguments?.getString("mode") == "panels"
        importPreview = arguments?.getString("mode") == "import"
        artwork = arguments?.getString("mode") == "art"
        catalog = arguments?.getString("mode") == "catalog"
        playlist = arguments?.getString("mode") == "playlist"
        start()
    }
    private lateinit var player: Playback
    private lateinit var activity: Activity
    private fun views(v: View): Sequence<View> = sequence {
        yield(v)
        if (v is ViewGroup) for (i in 0 until v.childCount) yieldAll(views(v.getChildAt(i)))
    }
    private fun click(label: String) {
        var ok = false
        runOnMainSync {
            val all = views(activity.window.decorView)
            var v = all.firstOrNull { it.contentDescription == label && it.isClickable }
                ?: all.lastOrNull { (it as? TextView)?.text?.toString() == label }
            while (v != null && !v.isClickable) v = v.parent as? View
            ok = v?.performClick() == true
        }
        if (!ok) capture("failed")
        check(ok) { label }
        waitForIdleSync()
    }
    private fun capture(key: String) {
        Thread.sleep(650)
        lateinit var bmp: Bitmap
        runOnMainSync {
            val root = activity.window.decorView
            bmp = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            root.draw(Canvas(bmp))
        }
        File(targetContext.cacheDir, "$key.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG,100,it) }
        bmp.recycle()
    }
    override fun onStart() {
        val result = Bundle()
        val latch = CountDownLatch(1)
        val connection = object : ServiceConnection {
            override fun onServiceConnected(n: ComponentName, b: IBinder) {
                player = (b as Playback.Link).service
                latch.countDown()
            }
            override fun onServiceDisconnected(n: ComponentName) {}
        }
        try {
            check(targetContext.packageName == "app.vynl.benchmark")
            if (catalog) {
                val home = Music.catalog("home:")
                result.putInt("chips", home.chips.size)
                result.putInt("shelves", home.shelves.size)
                check(home.shelves.isNotEmpty() && !home.signed)
                if (home.continuation.isNotEmpty()) {
                    val more = Music.catalog("more:" + home.continuation)
                    result.putInt("more", more.shelves.size)
                }
                home.chips.firstOrNull()?.let {
                    result.putInt("filtered", Music.catalog("home:" + it.params).shelves.size)
                }
                for (filter in listOf("all", "songs", "albums", "artists", "playlists", "community", "videos")) {
                    val items = Music.catalog("lookup:$filter:$query").shelves.flatMap { it.entries }
                    result.putInt(filter, items.size)
                    if (filter in listOf("albums", "artists", "playlists") && items.isNotEmpty()) {
                        val list = Music.catalog("collection:" + items.first().target)
                        result.putInt(filter + "Tracks", list.shelves.sumOf { it.songs.size })
                    }
                }
                result.putInt("suggestions", Music.catalog("suggest:" + query.take(4)).suggestions.size)
                activity = startActivitySync(Intent(targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                Thread.sleep(2500)
                capture("catalog")
                click(Core.tr("search"))
                runOnMainSync {
                    val input = views(activity.window.decorView).filterIsInstance<android.widget.EditText>().first()
                    input.setText(query)
                    input.onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH)
                }
                Thread.sleep(2200)
                capture("search")
                click(Core.tr("albums"))
                Thread.sleep(1800)
                capture("albums")
                finish(Activity.RESULT_OK, result)
                return
            }
            if (artwork) {
                val song = Music.browse("search:$query").first { it.art.isNotEmpty() }
                result.putString("provider", android.net.Uri.parse(song.art).host)
                repeat(2) { i ->
                    val loaded = CountDownLatch(1)
                    val start = SystemClock.elapsedRealtime()
                    runOnMainSync {
                        Covers.prepare(targetContext, song, false)
                        Covers.show(android.widget.ImageView(targetContext), song, true) { bitmap ->
                            result.putInt("pixels$i", bitmap.width)
                            result.putLong("coverMs$i", SystemClock.elapsedRealtime() - start)
                            loaded.countDown()
                        }
                    }
                    check(loaded.await(18, TimeUnit.SECONDS))
                }
                finish(Activity.RESULT_OK, result)
                return
            }
            if (importPreview) {
                val preview = SpotifyImport.publicPlaylist("37i9dQZF1DXcBWIGoYBM5M")
                result.putInt("tracks", preview.tracks.size)
                val count = preview.tracks.take(3).count {
                    SpotifyImport.match(it, SpotifyImport.search(it)) != null
                }
                result.putInt("matchedInFirstThree", count)
                check(count > 0)
                finish(Activity.RESULT_OK, result)
                return
            }
            if (playlist) {
                val tracks = Music.browse("search:$query").take(14)
                check(tracks.size >= 4)
                val title = "Vynl Weekend"
                val items = tracks + Song("source-15", "Unmatched", "Example", "")
                val data = org.json.JSONArray(items.map { it.json() }).toString()
                targetContext.getSharedPreferences("imports", Context.MODE_PRIVATE).edit()
                    .putStringSet("keys", setOf("test")).putString("test.name", title)
                    .putString("test.found", data).putString("test.source", data)
                    .putInt("test.total", items.size).putInt("test.count", tracks.size).commit()
                activity = startActivitySync(Intent(targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                targetContext.bindService(Intent(targetContext, Playback::class.java), connection, Context.BIND_AUTO_CREATE)
                check(latch.await(8, TimeUnit.SECONDS))
                click(Core.tr("library"))
                click(title)
                Thread.sleep(2600)
                capture("imported")
                runOnMainSync {
                    player.play(tracks, 0)
                    if (player.loading || player.playing) player.toggle()
                }
                Thread.sleep(2200)
                click(tracks.first().title)
                Thread.sleep(1400)
                var stable = false
                runOnMainSync {
                    fun cover() = views(activity.window.decorView).filterIsInstance<android.widget.ImageView>()
                        .maxBy { it.width }
                    val first = cover()
                    val image = first.drawable
                    repeat(3) { i ->
                        player.toggle()
                        check(cover() === first)
                        player.seek(player.duration / (2 + i))
                        if (player.playing || player.loading) player.toggle()
                        check(cover() === first && first.drawable === image)
                    }
                    stable = image != null && first.width > 300 && player.duration > 0
                }
                result.putString("stableArtwork", stable.toString())
                check(stable)
                targetContext.unbindService(connection)
                finish(Activity.RESULT_OK, result)
                return
            }
            activity = startActivitySync(Intent(targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            runOnMainSync {
                val notice = TextView(activity).apply {
                    text = Core.tr("test-name")
                    gravity = android.view.Gravity.CENTER
                    setTextColor(android.graphics.Color.WHITE)
                    setBackgroundColor(0xFF205841.toInt())
                }
                activity.addContentView(notice, android.widget.FrameLayout.LayoutParams(-1, 52))
            }
            targetContext.bindService(Intent(targetContext, Playback::class.java), connection, Context.BIND_AUTO_CREATE)
            check(latch.await(8, TimeUnit.SECONDS))
            val list = Music.browse("search:$query").take(3)
            check(list.size == 3)
            if (!panels) for (i in list.indices) {
                val start = SystemClock.elapsedRealtime()
                runOnMainSync { if (i == 0 || player.queue != list) player.play(list, i) else player.step(1) }
                var started = false
                while (SystemClock.elapsedRealtime() - start < 16000) {
                    var failed = false
                    runOnMainSync {
                        started = player.index == i && player.playing && player.position > 0
                        failed = !player.loading && !player.playing
                    }
                    if (started || failed) break
                    Thread.sleep(20)
                }
                result.putLong("track${i}Ms", if (started) SystemClock.elapsedRealtime() - start else -1)
                if (started && i != list.lastIndex) Thread.sleep(4000)
            }
            if (!panels) {
                runOnMainSync { if (player.playing || player.loading) player.toggle() }
                targetContext.unbindService(connection)
                finish(Activity.RESULT_OK, result)
                return
            }
            runOnMainSync {
                player.shuffle = false
                if (player.playing || player.loading) player.toggle()
                if (player.queue != list || player.index != list.lastIndex) {
                    player.play(list, list.lastIndex)
                    player.toggle()
                }
                list.forEach { player.append(it) }
            }
            capture("home")
            click(list.last().title)
            capture("player")
            click(Core.tr("queue"))
            capture("queue")
            click(Core.tr("remove"))
            var queueOk = false
            runOnMainSync {
                player.editUpcoming(4, 3)
                queueOk = player.queue == list + listOf(list[2], list[1])
            }
            check(queueOk)
            click(Core.tr("lyrics"))
            Thread.sleep(3300)
            capture("lyrics")
            click(Core.tr("back"))
            click(Core.tr("back"))
            click(Core.tr("library"))
            capture("library")
            result.putString("panels", "passed")
            targetContext.unbindService(connection)
            finish(Activity.RESULT_OK, result)
        } catch (error: Throwable) {
            result.putString("failure", error.javaClass.simpleName)
            if (error is IllegalStateException) result.putString("click", error.message)
            result.putString("location", error.stackTrace.firstOrNull()?.toString())
            finish(Activity.RESULT_CANCELED, result)
        }
    }
}
