package app.vynl

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

data class PlayerUiState(
    val queue: List<Song> = emptyList(),
    val index: Int = 0,
    val song: Song? = null,
    val playing: Boolean = false,
    val loading: Boolean = false,
    val shuffle: Boolean = false,
    val repeatMode: Int = 0,
    val timerActive: Boolean = false,
    val quality: AudioQuality? = null,
)

class PlayerController(private val library: Library) {
    var service by mutableStateOf<Playback?>(null)
        private set
    var state by mutableStateOf(PlayerUiState())
        private set
    var position by mutableIntStateOf(0)
        private set
    var buffered by mutableIntStateOf(0)
        private set
    var duration by mutableIntStateOf(0)
        private set
    var favorites by mutableStateOf<Set<String>>(emptySet())
        private set
    var libraryVersion by mutableIntStateOf(0)
        private set

    private var lastHistory: List<Song> = emptyList()
    private var lastPlayCount = 0

    fun attach(playback: Playback?) {
        service = playback
        playback?.changed = { sync() }
        sync()
    }

    fun detach() {
        service?.changed = null
    }

    fun sync() {
        val playback = service ?: return
        val song = playback.song
        val next = PlayerUiState(
            queue = playback.queue,
            index = playback.index,
            song = song,
            playing = playback.playing,
            loading = playback.loading,
            shuffle = playback.shuffle,
            repeatMode = playback.repeatMode,
            timerActive = playback.timerActive,
            quality = playback.quality,
        )
        if (next != state) state = next
        if (playback.duration != duration) duration = playback.duration
        position = playback.position
        buffered = playback.buffered
        refreshFavorites()
        val history = library.songs("history")
        val count = song?.let(library::playCount) ?: 0
        if (history != lastHistory || count != lastPlayCount) {
            lastHistory = history
            lastPlayCount = count
            libraryVersion++
        }
    }

    fun tick() {
        val playback = service ?: return
        position = playback.position
        buffered = playback.buffered
        val currentDuration = playback.duration
        if (currentDuration != duration) duration = currentDuration
        val current = state
        val playing = playback.playing
        val loading = playback.loading
        if (playing != current.playing || loading != current.loading) {
            state = current.copy(playing = playing, loading = loading)
        }
    }

    fun refreshFavorites() {
        val ids = library.songs("favorites").mapTo(HashSet()) { it.id }
        if (ids != favorites) favorites = ids
    }

    fun toggleFavorite(song: Song) {
        library.toggle(song)
        refreshFavorites()
        libraryVersion++
    }

    fun play(songs: List<Song>, at: Int, shuffle: Boolean = false) {
        val playback = service ?: return
        playback.shuffle = false
        if (shuffle) {
            val ordered = songs.toMutableList()
            val first = ordered.removeAt(at)
            ordered.shuffle()
            ordered.add(0, first)
            playback.play(ordered, 0)
        } else {
            playback.play(songs, at)
        }
        sync()
    }

    fun toggle() {
        service?.toggle()
    }

    fun step(delta: Int) {
        service?.step(delta)
    }

    fun seek(ms: Int) {
        service?.seek(ms)
        position = ms.coerceAtLeast(0)
    }

    fun append(song: Song, next: Boolean = false) {
        service?.append(song, next)
    }

    fun editUpcoming(from: Int, to: Int?) {
        service?.editUpcoming(from, to)
    }

    fun clearUpcoming() {
        service?.clearUpcoming()
    }

    fun toggleShuffle() {
        val playback = service ?: return
        playback.shuffle = !playback.shuffle
        sync()
    }

    fun cycleRepeat() {
        val playback = service ?: return
        playback.repeatMode = (playback.repeatMode + 1) % 3
        sync()
    }

    fun sleep(minutes: Int) {
        service?.sleep(minutes)
        sync()
    }
}
