package app.vynl

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.view.Gravity
import android.widget.*
import app.vynl.Core.tr
import java.security.MessageDigest
import java.util.concurrent.Executors

class Connections(private val host: Activity, private val openPlaylist: (String, List<Song>) -> Unit,
                  private val refresh: () -> Unit) {
    private val accounts = Accounts(host)
    private val sync = PlaylistSync(accounts)
    private val worker = Executors.newSingleThreadExecutor()
    private var busy = false
    private var generation = 0
    private var dialog: AlertDialog? = null
    val name get() = accounts.googleName
    val avatar get() = accounts.avatar
    val session get() = accounts.session

    fun connect() = google { }
    fun restore() {
        val savedId = accounts.store.getString("googleId", null) ?: return
        accounts.authorize({}, interactive = false) {
            worker.execute {
                val restored = runCatching { accounts.identifyGoogle(savedId) }
                Music.main.post { if (!host.isDestroyed && restored.isSuccess) refresh() }
            }
        }
    }

    fun accountHome(): CatalogPage {
        val token = requireNotNull(session)
        val page = sync.accountHome()
        check(session == token)
        return page
    }

    fun playlist(id: String): List<Song> {
        val token = requireNotNull(session)
        return sync.youtubeTracks(Playlist(id, "")).also { check(session == token) }
    }

    fun destroy() {
        dialog?.dismiss()
        accounts.cancel()
        worker.shutdownNow()
    }

    private fun showDialog(builder: AlertDialog.Builder) {
        if (host.isDestroyed || host.isFinishing) return
        dialog?.dismiss()
        dialog = builder.show()
    }

    private fun message(text: String) {
        showDialog(AlertDialog.Builder(host).setTitle(tr("sync")).setMessage(text)
            .setPositiveButton(tr("close"), null))
    }

    private fun errorText(error: Throwable): String = if (error is SpotifyAccess) tr(error.key)
    else tr(when ((error as? HttpFailure)?.status) {
        401 -> "reconnect"
        403, 404 -> "access-error"
        429 -> "sync-rate"
        else -> "sync-failed"
    })

    private fun retrySpotify() {
        runJob(accounts::identifySpotify) { show() }
    }

    private fun showError(error: Throwable) {
        if (error !is SpotifyAccess) return message(errorText(error))
        val builder = AlertDialog.Builder(host).setTitle(tr("spotify")).setMessage(errorText(error))
            .setNegativeButton(tr("close"), null)
        if (error.key == "spotify-reconnect") {
            builder.setPositiveButton(tr("setup")) { _, _ -> setup() }
        } else {
            builder.setPositiveButton(tr("spotify-console")) { _, _ ->
                runCatching { host.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(accounts.dashboard))) }
                    .onFailure { message(accounts.dashboard) }
            }
            if (accounts.spotifyPending) {
                builder.setNeutralButton(tr("spotify-verify")) { _, _ -> retrySpotify() }
            }
        }
        showDialog(builder)
    }

    private fun <T> runJob(job: () -> T, cancelable: Boolean = true, done: (T) -> Unit) {
        if (busy) return
        busy = true
        val ticket = ++generation
        val work = worker.submit {
            val answer = runCatching(job)
            Music.main.post {
                if (generation != ticket) return@post
                busy = false
                if (host.isDestroyed || host.isFinishing) return@post
                dialog?.dismiss()
                answer.onSuccess(done).onFailure(::showError)
            }
        }
        val loading = AlertDialog.Builder(host).setMessage(tr("sync-loading")).setCancelable(false)
            .setView(ProgressBar(host).apply { inset(24, 18) })
        if (cancelable) loading.setNegativeButton(tr("cancel")) { _, _ ->
            generation++
            busy = false
            work.cancel(true)
            accounts.cancel()
        }
        showDialog(loading)
    }

    private fun google(next: () -> Unit) {
        val previous = accounts.store.getString("googleId", null)
        accounts.authorize(::googleIssue) {
            runJob({ accounts.identifyGoogle() }) {
                refresh()
                if (previous != null && previous != accounts.store.getString("googleId", null)) show()
                else next()
            }
        }
    }

    private fun googleIssue(code: Int?) {
        val detail = when (code) {
            null, 16, 12501 -> tr("google-canceled")
            7 -> tr("offline")
            else -> tr("google-error")
        }
        val status = code?.let { " ($it)" }.orEmpty()
        showDialog(AlertDialog.Builder(host).setTitle(tr("login-google")).setMessage(detail + status)
            .setPositiveButton(tr("retry")) { _, _ -> connect() }
            .setNeutralButton(tr("setup")) { _, _ -> setup() }
            .setNegativeButton(tr("close"), null))
    }

    fun result(intent: Intent?) = accounts.googleResult(intent, ::googleIssue) { google(::show) }

    private fun row(title: String, detail: String, action: () -> Unit) = with(host) {
        column().apply {
            inset(20, 12)
            put(label(title, 17, WHITE, true, 3))
            if (detail.isNotEmpty()) put(label(detail, 14, SECONDARY, lines = 5).apply { inset(0, 4) })
            minimumHeight = dp(54)
            gravity = Gravity.CENTER_VERTICAL
            tap { dialog?.dismiss(); action() }
        }
    }

    fun show(): Unit = with(host) {
        if (busy) return@with
        val connected = name.isNotEmpty() && accounts.spotifyName.isNotEmpty()
        val body = column()
        body.put(row(tr("youtube"), name.ifEmpty { tr("login-google") }) {
            if (name.isEmpty()) google(::show) else accountMenu(true)
        })
        if (accounts.spotifyPending) {
            body.put(row(tr("spotify-check"), tr("spotify-pending"), ::retrySpotify))
            body.put(row(tr("disconnect") + " · " + tr("spotify"), "") {
                accounts.disconnect(false)
                show()
            })
        } else {
            body.put(row(tr("spotify"), accounts.spotifyName.ifEmpty { tr("login-spotify") }) {
                if (accounts.spotifyName.isEmpty()) setup() else accountMenu(false)
            })
        }
        body.put(row(tr("setup"), tr("setup-hint"), ::setup))
        if (connected) {
            val links = sync.links()
            body.put(label(tr("pairs"), 20, WHITE, true).apply { inset(20, 12) })
            for (link in links) {
                body.put(row(link.toString(), tr("pair-info")) {
                    val actions = arrayOf(tr("check-pair"), tr("unlink"))
                    showDialog(AlertDialog.Builder(host).setTitle(link.toString()).setItems(actions) { _, index ->
                        if (index == 0) google { review(listOf(link)) }
                        else { sync.save(links - link); show() }
                    })
                })
            }
            body.put(row(tr("pair-add"), tr("pair-note")) { google { addPair() } })
            if (links.isNotEmpty()) {
                body.put(row(tr("check-all"), tr("pair-note")) { google { review(links) } })
            }
        }
        showDialog(AlertDialog.Builder(host).setTitle(tr("sync"))
            .setView(ScrollView(host).apply { addView(body) }).setPositiveButton(tr("close"), null))
    }

    private fun accountMenu(google: Boolean) {
        val options = if (google) listOf("open-playlists", "disconnect") else listOf("disconnect")
        showDialog(AlertDialog.Builder(host).setTitle(if (google) name else accounts.spotifyName)
            .setItems(options.map(::tr).toTypedArray()) { _, i ->
                if (options[i] == "open-playlists") library()
                else {
                    accounts.disconnect(google)
                    refresh()
                    show()
                }
            })
    }

    @Suppress("DEPRECATION")
    private fun setup(): Unit = with(host) {
        val signature = host.packageManager.getPackageInfo(host.packageName, PackageManager.GET_SIGNATURES)
            .signatures!!.first().toByteArray()
        val sha = MessageDigest.getInstance("SHA-1").digest(signature).joinToString(":") { "%02X".format(it) }
        val body = column().apply { inset(18, 12) }
        fun link(key: String, url: String) {
            body.put(label(tr(key), 15, GREEN, true, 2).apply {
                minimumHeight = dp(48)
                tap { runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } }
            })
        }
        body.put(label(tr("google-config"), 14, SECONDARY, lines = 8))
        body.put(label(host.packageName + "\n" + sha, 14, WHITE, true, 6).apply {
            inset(0, 8)
            setTextIsSelectable(true)
        })
        link("google-console", "https://console.cloud.google.com/auth/clients")
        body.put(label(tr("spotify-config"), 14, SECONDARY, lines = 6))
        body.put(label(REDIRECT, 14, WHITE, true, 3).apply { inset(0, 8); setTextIsSelectable(true) })
        link("spotify-console", accounts.dashboard)
        val field = EditText(host).apply {
            setSingleLine()
            hint = tr("client-id")
            setText(accounts.clientId)
            setTextColor(WHITE)
        }
        body.put(field)
        val login = label(tr("login-spotify"), 16, DARK, true, 2).apply {
            gravity = Gravity.CENTER
            surface(GREEN, 24)
            tap {
                val id = field.text.toString().trim()
                if (!id.matches(Regex("[a-zA-Z0-9]{32}"))) { field.error = tr("client-error"); return@tap }
                if (accounts.spotifyName.isNotEmpty()) accounts.disconnect(false)
                runJob({ accounts.loginSpotify(id) }) { show() }
            }
        }
        body.put(login, MATCH, 50, margin = 4)
        showDialog(AlertDialog.Builder(host).setTitle(tr("setup"))
            .setView(ScrollView(host).apply { addView(body) }).setNegativeButton(tr("back")) { _, _ -> show() })
    }

    private fun pick(title: String, lists: List<Playlist>, choose: (Playlist) -> Unit) {
        if (lists.isEmpty()) { message(tr("no-playlists")); return }
        showDialog(AlertDialog.Builder(host).setTitle(title)
            .setItems(lists.map { it.name }.toTypedArray()) { _, i -> choose(lists[i]) }
            .setNegativeButton(tr("cancel"), null))
    }

    fun library() {
        google {
            runJob(sync::googleLists) { lists ->
                pick(tr("youtube"), listOf(Playlist("LL", tr("favorites"))) + lists) { list ->
                    runJob({ sync.youtubeTracks(list) }) { tracks ->
                        if (tracks.isEmpty()) message(tr("empty-playlist"))
                        else openPlaylist(list.name, tracks)
                    }
                }
            }
        }
    }

    private fun addPair() {
        val old = sync.links()
        runJob({ sync.googleLists() to sync.spotifyLists() }) { (youtube, spotify) ->
            pick(tr("youtube"), youtube.filter { yt -> old.none { it.youtube.id == yt.id } }) { yt ->
                pick(tr("spotify"), spotify.filter { sp -> old.none { it.spotify.id == sp.id } }) { sp ->
                    sync.save(old + Link(yt, sp))
                    show()
                }
            }
        }
    }

    private fun review(links: List<Link>) {
        runJob({
            links.map { link -> link to runCatching { sync.review(link) } }
        }) { results ->
            val issues = results.mapNotNull { (link, result) ->
                result.exceptionOrNull()?.let { link.toString() + "\n" + errorText(it) }
            }
            val rows = results.flatMap { it.second.getOrDefault(emptyList()) }
            val changes = rows.filter { it.match != null }
            val missed = rows.filter { it.match == null }.map { it.source.title + " · " + it.source.artist }
            val summary = (issues + if (missed.isEmpty()) emptyList() else listOf(tr("no-match")) + missed)
                .joinToString("\n")
            if (changes.isEmpty()) {
                message(summary.ifEmpty { tr("up-to-date") })
                return@runJob
            }
            val selected = BooleanArray(changes.size) { changes[it].sure }
            val choices = changes.map {
                val service = tr(if (it.toGoogle) "youtube" else "spotify")
                val match = requireNotNull(it.match)
                val check = if (it.sure) "" else tr("review") + " · " + it.source.title + " · " + it.source.artist + "\n"
                check + match.title + " · " + match.artist + "\n" + service + " · " + it.destination.name
            }
            fun preview() {
                val builder = AlertDialog.Builder(host).setTitle(tr("review-title"))
                    .setMultiChoiceItems(choices.toTypedArray(), selected) { _, i, on -> selected[i] = on }
                    .setNegativeButton(tr("cancel"), null)
                    .setPositiveButton(tr("apply")) { _, _ ->
                        val approved = changes.filterIndexed { i, _ -> selected[i] }
                        if (approved.isNotEmpty()) google { write(approved) }
                    }
                if (summary.isNotEmpty()) builder.setNeutralButton(tr("skipped")) { _, _ ->
                    showDialog(AlertDialog.Builder(host).setMessage(summary).setPositiveButton(tr("back")) { _, _ -> preview() })
                }
                showDialog(builder)
            }
            preview()
        }
    }

    private fun write(rows: List<Suggestion>) {
        runJob({
            var count = 0
            val errors = mutableListOf<String>()
            for ((link, batch) in rows.groupBy { it.link }) {
                runCatching { sync.apply(batch) { count += it } }
                    .onFailure { errors.add(link.toString() + "\n" + errorText(it)) }
            }
            (listOf(tr("added") + " " + count) + errors).joinToString("\n")
        }, cancelable = false, done = ::message)
    }
}
