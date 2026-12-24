package app.vynl

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import app.vynl.Core.tr

class MainActivity : ComponentActivity(), ServiceConnection {
    private val library by lazy { Library(this) }
    lateinit var ui: UiState
        private set
    lateinit var controller: PlayerController
        private set
    lateinit var connections: Connections
        private set
    lateinit var imports: Imports
        private set
    private var service: Playback? = null
    private var bound = false
    private var active = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            window.isNavigationBarContrastEnforced = false
        }

        ui = UiState()
        val prefs = getSharedPreferences("ui", MODE_PRIVATE)
        ui.theme = prefs.getString("theme", "dark") ?: "dark"
        ui.tab = savedInstanceState?.getString("tab") ?: "home"
        ui.libraryView = savedInstanceState?.getString("libraryView") ?: "main"
        controller = PlayerController(library)

        connections = Connections(
            this,
            { name, songs ->
                ui.openPlaylist(PlaylistPage(name, connections.name.ifEmpty { tr("youtube") }, "", songs))
            },
        ) {
            ui.detailStack = emptyList()
            ui.playlist = null
            ui.accountVersion++
        }
        imports = Imports(
            this,
            { songs, index -> controller.play(songs, index) },
            { page -> ui.openPlaylist(page) },
            {
                ui.importVersion++
                ui.libraryVersion++
            },
        )

        setContent {
            VynlApp(
                activity = this,
                ui = ui,
                controller = controller,
                connections = connections,
                imports = imports,
                library = library,
            )
        }

        bindService(Intent(this, Playback::class.java), this, BIND_AUTO_CREATE)
        bound = true
        connections.restore()
        handleShare(intent)
    }

    fun ensureBluetoothPermission() {
        if (Build.VERSION.SDK_INT >= 31 &&
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 494)
        }
    }

    override fun onStart() {
        super.onStart()
        active = true
        controller.attach(service)
    }

    override fun onStop() {
        active = false
        controller.detach()
        super.onStop()
    }

    override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
        service = (binder as? Playback.Link)?.service
        if (active) controller.attach(service)
    }

    override fun onServiceDisconnected(name: ComponentName?) {
        service = null
        if (active) controller.attach(null)
    }

    override fun onDestroy() {
        if (bound) {
            unbindService(this)
            bound = false
        }
        if (::connections.isInitialized) connections.destroy()
        if (::imports.isInitialized) imports.destroy()
        controller.detach()
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("tab", ui.tab)
        outState.putString("libraryView", ui.libraryView)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShare(intent)
    }

    private fun handleShare(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val text = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
        if (text.isEmpty()) return
        if (youtubeLink(text) != null) {
            ui.openTab("search")
            ui.searchText = text
            ui.searchSubmitted = text
            ui.searchRequest = text
        } else {
            ui.openTab("library")
            imports.prompt(text)
        }
        intent.removeExtra(Intent.EXTRA_TEXT)
    }

    fun setThemeChoice(value: String) {
        ui.theme = value
        getSharedPreferences("ui", MODE_PRIVATE).edit().putString("theme", value).apply()
    }

    fun openFiles() {
        val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("audio/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        @Suppress("DEPRECATION")
        startActivityForResult(pick, 100)
    }

    fun shareSong(song: Song) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, "https://music.youtube.com/watch?v=" + song.id)
        startActivity(Intent.createChooser(send, tr("share")))
    }

    fun startRadio(song: Song) {
        Music.io.execute {
            val songs = runCatching { Music.browse("radio:" + song.id) }.getOrDefault(emptyList())
            Music.main.post {
                if (isDestroyed) return@post
                if (songs.isEmpty()) ui.showNotice(tr("empty"))
                else controller.play((listOf(song) + songs).distinctBy { it.id }, 0)
            }
        }
    }

    @Deprecated("Platform document picker")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == Imports.PICK) {
            if (resultCode == RESULT_OK) data?.data?.let(imports::openFile)
            return
        }
        if (requestCode == GOOGLE_REQUEST) {
            connections.result(data)
            return
        }
        if (requestCode != 100 || resultCode != RESULT_OK || data == null) return
        val uris = mutableListOf<Uri>()
        data.data?.let { uris.add(it) }
        data.clipData?.let { clip ->
            repeat(minOf(clip.itemCount, 100)) { uris.add(clip.getItemAt(it).uri) }
        }
        Music.io.execute {
            val songs = uris.distinct().filter { it.scheme == "content" }.mapNotNull { uri ->
                runCatching {
                    contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    val name = contentResolver.query(
                        uri,
                        arrayOf(OpenableColumns.DISPLAY_NAME),
                        null,
                        null,
                        null,
                    )?.use {
                        if (it.moveToFirst()) it.getString(0) else null
                    } ?: uri.lastPathSegment.orEmpty()
                    Song(uri.toString(), name.substringBeforeLast('.'), tr("device"), "")
                }.getOrNull()
            }
            Music.main.post {
                if (isDestroyed) return@post
                if (songs.isEmpty()) ui.showNotice(tr("error")) else controller.play(songs, 0)
            }
        }
    }
}
