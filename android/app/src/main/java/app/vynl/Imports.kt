package app.vynl

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.*
import app.vynl.Core.tr
import org.json.JSONArray
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class Imports(private val host: Activity, private val play: (List<Song>, Int) -> Unit,
              private val showPlaylist: (PlaylistPage) -> Unit,
              private val changed: () -> Unit) {
    private val store = host.getSharedPreferences("imports", Context.MODE_PRIVATE)
    private val pool = Executors.newFixedThreadPool(2)
    private var dialog: AlertDialog? = null
    private var job: Future<*>? = null
    private var generation = 0
    private var matching = false

    companion object { const val PICK = 491 }

    fun destroy() {
        generation++
        dialog?.dismiss()
        job?.cancel(true)
        pool.shutdownNow()
    }

    private fun show(builder: AlertDialog.Builder): AlertDialog {
        dialog?.dismiss()
        return builder.show().also { dialog = it }
    }

    private fun problem(key: String) {
        show(AlertDialog.Builder(host).setTitle(tr("import-spotify")).setMessage(tr(key))
            .setPositiveButton(tr("retry")) { _, _ -> prompt() }
            .setNegativeButton(tr("close"), null))
    }

    fun prompt(text: String = ""): Unit = with(host) {
        if (matching) return@with
        val field = EditText(host).apply {
            hint = tr("import-link")
            setText(text)
            setSingleLine()
            setTextColor(WHITE)
            setSelectAllOnFocus(true)
        }
        val body = column().apply {
            inset(20, 12)
            put(label(tr("import-detail"), 15, SECONDARY, lines = 8))
            put(field, MATCH, 56)
        }
        val popup = show(AlertDialog.Builder(host).setTitle(tr("import-spotify")).setView(body)
            .setNeutralButton(tr("import-file")) { _, _ ->
                val open = Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
                    .addCategory(Intent.CATEGORY_OPENABLE)
                runCatching { host.startActivityForResult(open, PICK) }.onFailure { problem("import-file-error") }
            }.setNegativeButton(tr("cancel"), null).setPositiveButton(tr("open"), null))
        popup.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val input = field.text.toString()
            if (SpotifyImport.id(input) == null) field.error = tr("import-invalid")
            else read("import-public-error") { listOf(SpotifyImport.publicPlaylist(input)) }
        }
    }

    fun openFile(uri: Uri) {
        if (uri.scheme != "content") return problem("import-file-error")
        read("import-file-error") {
            requireNotNull(host.contentResolver.openInputStream(uri)).use(SpotifyImport::fromFile)
        }
    }

    private fun read(error: String, load: () -> List<ImportList>) {
        val ticket = ++generation
        show(AlertDialog.Builder(host).setMessage(tr("import-reading")).setCancelable(false)
            .setNegativeButton(tr("cancel")) { _, _ -> generation++; job?.cancel(true) })
        job = pool.submit {
            val lists = runCatching(load).getOrNull().orEmpty()
            Music.main.post {
                if (host.isDestroyed || generation != ticket) return@post
                when (lists.size) {
                    0 -> problem(error)
                    1 -> preview(lists.first())
                    else -> show(AlertDialog.Builder(host).setTitle(tr("import-choose"))
                        .setItems(lists.map { it.title + " · " + it.tracks.size }.toTypedArray()) { _, i -> preview(lists[i]) }
                        .setNegativeButton(tr("cancel"), null))
                }
            }
        }
    }

    private fun preview(source: ImportList) {
        val note = if (source.preview) tr("import-preview") else tr("import-local")
        val sample = source.tracks.take(4).joinToString("\n") { it.title + " · " + it.artist }
        show(AlertDialog.Builder(host).setTitle(source.title)
            .setMessage("${source.tracks.size} ${tr("import-songs")}\n\n$sample\n\n$note")
            .setPositiveButton(tr("import-start")) { _, _ ->
                val existing = keys().firstOrNull { store.getString("$it.name", "") == source.title }
                if (existing == null) match(source, UUID.randomUUID().toString())
                else show(AlertDialog.Builder(host).setTitle(source.title).setMessage(tr("import-replace"))
                    .setPositiveButton(tr("import-update")) { _, _ -> match(source, existing) }
                    .setNegativeButton(tr("cancel"), null))
            }.setNegativeButton(tr("cancel"), null))
    }

    private fun match(source: ImportList, key: String, previous: List<Song> = emptyList()) {
        val tracks = source.tracks
        val found = tracks.mapIndexed { i, item -> previous.getOrNull(i)?.takeUnless(::missing) ?: item }.toMutableList()
        val todo = found.indices.filter { missing(found[it]) }.groupBy { tracks[it].title to tracks[it].artist }
            .values.toList()
        if (todo.isEmpty()) return
        val ticket = ++generation
        matching = true
        val offset = AtomicInteger()
        val stop = AtomicBoolean()
        val remaining = AtomicInteger(2)
        val status = host.label("", 15, WHITE, true).apply { inset(20, 12) }
        val progress = ProgressBar(host, null, android.R.attr.progressBarStyleHorizontal).apply { max = tracks.size }
        var checked = found.count { !missing(it) }
        var count = checked
        fun update() {
            status.text = "${tr("import-matched")} $count / ${tracks.size}"
            progress.progress = checked
        }
        update()
        val box = host.column().apply { inset(14, 16); put(status); put(progress, MATCH, 10) }
        val popup = show(AlertDialog.Builder(host).setTitle(source.title).setView(box).setCancelable(false)
            .setNegativeButton(tr("cancel")) { _, _ -> generation++; stop.set(true); matching = false }
            .setPositiveButton(tr("import-keep"), null))
        fun save() {
            if (ticket != generation) return
            generation++
            matching = false
            stop.set(true)
            if (count == 0) { problem("import-none"); return }
            val save = {
                persist(key, source, found)
                changed()
                open(key)
            }
            if (store.contains("$key.name") && previous.isEmpty() && count < store.getInt("$key.count", 0)) {
                show(AlertDialog.Builder(host).setMessage(tr("import-fewer"))
                    .setPositiveButton(tr("import-update")) { _, _ -> save() }.setNegativeButton(tr("cancel"), null))
            } else save()
        }
        popup.getButton(AlertDialog.BUTTON_POSITIVE).apply {
            isEnabled = count > 0
            setOnClickListener { save() }
        }
        repeat(2) {
            pool.execute {
                var failures = 0
                while (!stop.get() && !Thread.currentThread().isInterrupted) {
                    val indices = todo.getOrNull(offset.getAndIncrement()) ?: break
                    val item = tracks[indices.first()]
                    val answer = runCatching { SpotifyImport.match(item, SpotifyImport.search(item)) }
                    val hit = answer.getOrNull()
                    failures = if (answer.isFailure) failures + 1 else 0
                    if ((answer.exceptionOrNull() as? HttpFailure)?.status == 429 || failures >= 3) stop.set(true)
                    Music.main.post {
                        if (ticket != generation || host.isDestroyed) return@post
                        if (hit != null) {
                            indices.forEach { index -> found[index] = hit }
                            count += indices.size
                            popup.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = true
                        }
                        checked += indices.size
                        update()
                    }
                }
                if (remaining.decrementAndGet() == 0) Music.main.post {
                    if (ticket == generation && !host.isDestroyed) save()
                }
            }
        }
    }

    data class Summary(
        val key: String,
        val title: String,
        val cover: String,
        val count: Int,
        val total: Int,
    )

    fun summaries(): List<Summary> = keys().map { key ->
        Summary(
            key = key,
            title = store.getString("$key.name", "").orEmpty(),
            cover = store.getString("$key.cover", "").orEmpty(),
            count = store.getInt("$key.count", 0),
            total = store.getInt("$key.total", 0),
        )
    }

    fun openImport(key: String) = open(key)

    private fun missing(song: Song) = song.id.startsWith("source-")
    private fun keys() = store.getStringSet("keys", emptySet()).orEmpty().sortedByDescending { store.getLong("$it.time", 0) }

    private fun persist(key: String, source: ImportList, found: List<Song>) {
        val cover = found.firstOrNull { !missing(it) && it.art.isNotBlank() }?.art.orEmpty()
        store.edit().putStringSet("keys", keys().toSet() + key).putString("$key.name", source.title)
            .putLong("$key.time", System.currentTimeMillis()).putString("$key.cover", cover)
            .putInt("$key.count", found.count { !missing(it) }).putInt("$key.total", found.size)
            .putString("$key.source", JSONArray(source.tracks.map { it.json() }).toString())
            .putString("$key.found", JSONArray(found.map { it.json() }).toString()).apply()
    }

    fun render(body: LinearLayout) = with(host) {
        body.put(row().apply {
            inset(16, 9)
            put(icon("like", GREEN, 28), 42, 48)
            put(column().apply {
                inset(10)
                put(label(tr("import-spotify"), 17, WHITE, true, 2))
                put(label(tr("import-short"), 13, SECONDARY, lines = 2))
            }, 0, WRAP, 1f)
            tap { prompt() }
        })
        for (key in keys()) {
            val title = store.getString("$key.name", "").orEmpty()
            val artUrl = store.getString("$key.cover", "").orEmpty()
            val count = store.getInt("$key.count", 0)
            val total = store.getInt("$key.total", 0)
            body.put(row().apply {
                inset(16, 6)
                put(art(Song("", title, "", artUrl)), 54, 54)
                put(column().apply {
                    inset(12)
                    put(label(title, 16, WHITE, true))
                    put(label("${tr("spotify")} · $count/$total ${tr("import-songs")}", 13, SECONDARY))
                }, 0, WRAP, 1f)
                put(icon("play", GREEN, 22) { play(found(key).filterNot(::missing), 0) }, 48, 48)
                tap { open(key) }
            })
        }
    }

    private fun found(key: String) = Song.list(store.getString("$key.found", "[]")!!)
    private fun open(key: String) {
        val title = store.getString("$key.name", "").orEmpty()
        val original = ImportList(title, Song.list(store.getString("$key.source", "[]")!!))
        val items = found(key).toMutableList()
        dialog?.dismiss()
        showPlaylist(PlaylistPage(title, tr("spotify") + " · " + tr("library-local"), "", items,
            find = { i ->
                choose(original.tracks[i]) { selected ->
                    items[i] = selected
                    persist(key, original, items)
                    open(key)
                }
            },
            retry = { match(original, key, items) },
            remove = {
                show(AlertDialog.Builder(host).setTitle(title).setMessage(tr("import-delete"))
                    .setPositiveButton(tr("remove")) { _, _ ->
                        val edit = store.edit().putStringSet("keys", keys().toSet() - key)
                        for (suffix in listOf("source", "found", "name", "count", "cover", "time", "total")) edit.remove("$key.$suffix")
                        edit.apply()
                        changed()
                    }.setNegativeButton(tr("cancel"), null))
            }))
    }
    private fun choose(item: Song, picked: (Song) -> Unit) {
        val ticket = ++generation
        show(AlertDialog.Builder(host).setMessage(tr("loading")).setCancelable(false)
            .setNegativeButton(tr("cancel")) { _, _ -> generation++; job?.cancel(true) })
        job = pool.submit {
            val choices = runCatching { SpotifyImport.search(item) }.getOrDefault(emptyList())
            Music.main.post {
                if (host.isDestroyed || ticket != generation) return@post
                val builder = AlertDialog.Builder(host).setTitle(item.title)
                    .setNegativeButton(tr("cancel"), null)
                if (choices.isEmpty()) builder.setMessage(tr("no-match"))
                else builder.setItems(choices.map { it.title + "\n" + it.artist }.toTypedArray()) { _, i -> picked(choices[i]) }
                show(builder)
            }
        }
    }
}
