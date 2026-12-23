package app.vynl

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

class UiState {
    var tab by mutableStateOf("home")
    var detailStack by mutableStateOf<List<Card>>(emptyList())
    var playlist by mutableStateOf<PlaylistPage?>(null)
    var libraryView by mutableStateOf("main")
    var expanded by mutableStateOf(false)
    var panel by mutableStateOf("art")
    var fullLyrics by mutableStateOf(false)
    var sheet by mutableStateOf<String?>(null)
    var sheetSong by mutableStateOf<Song?>(null)
    var queueIndex by mutableIntStateOf(-1)
    var theme by mutableStateOf("dark")
    var accountVersion by mutableIntStateOf(0)
    var importVersion by mutableIntStateOf(0)
    var libraryVersion by mutableIntStateOf(0)
    var searchRequest by mutableStateOf<String?>(null)
    var searchText by mutableStateOf("")
    var searchSubmitted by mutableStateOf("")
    var searchFilter by mutableStateOf("all")
    var notice by mutableStateOf<String?>(null)
    var noticeVersion by mutableIntStateOf(0)

    fun showNotice(message: String) {
        notice = message
        noticeVersion++
    }

    fun openTab(key: String) {
        tab = key
        detailStack = emptyList()
        playlist = null
        libraryView = "main"
        expanded = false
        panel = "art"
        fullLyrics = false
        sheet = null
        sheetSong = null
    }

    fun openLibraryView(key: String) {
        libraryView = key
        detailStack = emptyList()
        playlist = null
        sheet = null
    }

    fun openArtist(name: String) {
        if (name.isBlank()) return
        expanded = false
        panel = "art"
        fullLyrics = false
        openDetail(Card(name, "", "", "artist:$name", null))
    }

    fun openDetail(card: Card) {
        playlist = null
        detailStack = detailStack + card
        sheet = null
    }

    fun openPlaylist(page: PlaylistPage) {
        libraryView = "main"
        detailStack = emptyList()
        playlist = page
        sheet = null
    }

    fun openPlayer(panel: String = "art") {
        expanded = true
        this.panel = panel
        fullLyrics = panel == "lyrics" && fullLyrics
        sheet = null
        sheetSong = null
    }

    fun closeSheet() {
        sheet = null
        sheetSong = null
    }
}
