package app.vynl

import android.app.*
import android.content.*
import android.media.*
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.Uri
import android.os.*
import android.widget.Toast
import app.vynl.Core.tr
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.hls.HlsMediaSource
import org.json.JSONObject
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo
import androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException

enum class AudioQuality { Local, DataSaver, High }

class Playback : Service() {
    inner class Link : Binder() { val service get() = this@Playback }
    override fun onBind(intent: Intent) = Link()

    private val handler = Handler(Looper.getMainLooper())
    private val audio by lazy { getSystemService(AudioManager::class.java) }
    private val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
    private var resumeOnFocus = false
    private val focus by lazy {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(attrs)
            .setOnAudioFocusChangeListener({ change ->
                when (change) {
                    AudioManager.AUDIOFOCUS_GAIN -> if (resumeOnFocus) resume()
                    AudioManager.AUDIOFOCUS_LOSS -> pause()
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> if (wanted) pause(transient = true)
                }
            }, handler).build()
    }
    private val unplug = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { pause() }
    }
    // Cover the gap between decoders while the screen is off.
    private val transition by lazy {
        getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "vynl:next")
            .apply { setReferenceCounted(false) }
    }
    private fun endTransition() { if (transition.isHeld) transition.release() }
    private var current: Slot? = null
    private var preferHlsUntil = 0L
    private var next: Slot? = null
    private val player get() = current?.decoder
    private val preload = Runnable { prime() }
    private lateinit var session: MediaSession
    private val library by lazy { Library(this) }
    private val ready get() = player?.playbackState == Player.STATE_READY
    private var active = false
    private var wanted = false
    private val expire = Runnable { retire() }
    private val timer = Runnable { timerActive = false; pause() }
    var timerActive = false
        private set
    var changed: (() -> Unit)? = null
    var queue = emptyList<Song>()
        private set
    var index = 0
        private set
    val song get() = queue.getOrNull(index)
    val playing get() = player?.isPlaying == true
    val loading get() = !ready && active && wanted
    val position get() = player?.currentPosition?.toInt() ?: 0
    val duration get() = player?.duration?.coerceAtLeast(0)?.toInt() ?: 0
    val buffered get() = player?.bufferedPosition?.toInt() ?: 0
    val quality: AudioQuality? get() = current?.quality
    private var original: List<Song>? = null
    var shuffle = false
        set(value) {
            if (value == field) return
            field = value
            if (value) {
                original = queue
                queue = queue.take(index + 1) + queue.drop(index + 1).shuffled()
            } else {
                val restore = original
                val track = song
                if (restore != null && track != null) {
                    index = restore.indexOf(track).coerceAtLeast(0)
                    queue = restore
                }
                original = null
            }
            queueChanged()
        }
    var repeatMode = 0
        set(value) { field = value; queueChanged() }

    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("music", tr("now"), NotificationManager.IMPORTANCE_LOW))
        session = MediaSession(this, "vynl").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = resume()
                override fun onPause() = pause()
                override fun onSkipToNext() = step(1)
                override fun onSkipToPrevious() = step(-1)
                override fun onSeekTo(pos: Long) = seek(pos.toInt())
                override fun onStop() = retire()
            })
        }
        val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(unplug, filter, RECEIVER_NOT_EXPORTED)
        else registerReceiver(unplug, filter)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, id: Int): Int {
        when (intent?.action) {
            "previous" -> step(-1)
            "next" -> step(1)
            "toggle" -> toggle()
            "stop" -> retire()
        }
        return START_NOT_STICKY
    }

    fun play(songs: List<Song>, at: Int) {
        val track = songs.getOrNull(at) ?: return
        val prepared = next?.takeIf { it.song == track && it.saver == library.saver }
        if (next !== prepared) next?.release()
        next = null
        if (songs !== queue) {
            original = if (shuffle) songs else null
            queue = if (shuffle) songs.take(at + 1) + songs.drop(at + 1).shuffled() else songs
        }
        val old = current
        val slot = prepared ?: Slot(track, library.saver)
        slot.at = at
        current = slot
        old?.decoder?.pause()
        handler.removeCallbacks(expire)
        handler.removeCallbacks(preload)
        index = at
        wanted = true
        resumeOnFocus = false
        if (!active) {
            startForegroundService(Intent(this, Playback::class.java))
            active = true
            session.isActive = true
        }
        transition.acquire(30_000L)
        if (prepared == null) current?.load()
        Covers.prepare(this, track, library.saver)
        if (ready) resume() else sync()
        old?.release()
    }

    private inner class Slot(var song: Song, val saver: Boolean) : Player.Listener {
        var decoder: ExoPlayer? = null
        var at: Int = -1
        var quality: AudioQuality = when {
            song.local -> AudioQuality.Local
            saver -> AudioQuality.DataSaver
            else -> AudioQuality.High
        }
        private var retried = false
        private var recorded = false
        private var stream: JSONObject? = null
        private var triedHls = false
        private var triedDirect = false
        private var resumeMs = 0L
        private var usingHls = false

        fun load() {
            if (song.local) return prepare(song.id, null)
            val resolution = runCatching { AudioResolution.resolve(song, library) }.getOrNull()
                ?: return fetch()
            if (resolution.isDone) {
                val resolved = resolution.getNow(song)
                if (resolved == song) fetch()
                else handler.post {
                    if (this !== current && this !== next) return@post
                    applyResolved(resolved)
                    fetch()
                }
            } else {
                resolution.whenComplete { resolved, _ ->
                    handler.post {
                        if (this !== current && this !== next) return@post
                        if (resolved != null) applyResolved(resolved)
                        fetch()
                    }
                }
            }
        }

        private fun applyResolved(resolved: Song) {
            if (resolved == song) return
            val previous = song
            song = resolved
            library.replaceSong(previous, resolved)
            Covers.prepare(this@Playback, resolved, saver)
            val position = at
            if (position in queue.indices && queue[position].id == previous.id) {
                queue = queue.toMutableList().also { it[position] = resolved }
                original = original?.map { if (it.id == previous.id) resolved else it }
                queueChanged()
            } else if (this === current) {
                changed?.invoke()
            }
        }

        private fun fetch() {
            Music.stream(song, saver, retried).whenComplete { stream, error ->
                handler.post {
                    if (this !== current && this !== next) return@post
                    if (stream == null) broken(when {
                        error == null -> "unavailable"
                        error is HttpFailure && error.status == 429 -> "rate-limited"
                        error is HttpFailure && error.status in 400..499 -> "unavailable"
                        else -> "offline"
                    }) else {
                        this.stream = stream
                        chooseFormat(SystemClock.elapsedRealtime() < preferHlsUntil)
                    }
                }
            }
        }

        private fun updateQuality(hls: Boolean) {
            val itag = stream?.optString("itag").orEmpty()
            val next = when {
                song.local -> AudioQuality.Local
                hls -> if (saver) AudioQuality.DataSaver else AudioQuality.High
                itag == "139" -> AudioQuality.DataSaver
                itag == "140" -> AudioQuality.High
                saver -> AudioQuality.DataSaver
                else -> AudioQuality.High
            }
            if (quality != next) {
                quality = next
                if (this === current) changed?.invoke()
            }
        }

        private fun chooseFormat(preferHls: Boolean) {
            val data = stream ?: return broken("unavailable")
            val direct = !triedDirect && data.has("url")
            if (!triedHls && data.has("hls") && (preferHls || !direct)) {
                triedHls = true
                Music.hls(data, saver).whenComplete { url, _ ->
                    handler.post {
                        if (this !== current && this !== next) return@post
                        if (url == null) chooseFormat(false)
                        else {
                            updateQuality(hls = true)
                            prepare(url, data.getString("ua"), hls = true)
                        }
                    }
                }
            } else if (direct) {
                triedDirect = true
                updateQuality(hls = false)
                prepare(data.getString("url"), data.getString("ua"))
            } else broken("unavailable")
        }

        private fun prepare(url: String, ua: String?, hls: Boolean = false) {
            try {
                usingHls = hls
                val http = DefaultHttpDataSource.Factory().setUserAgent(ua)
                    .setConnectTimeoutMs(6000).setReadTimeoutMs(8000)
                val policy = object : DefaultLoadErrorHandlingPolicy() {
                    override fun getRetryDelayMsFor(info: LoadErrorInfo): Long {
                        val code = (info.exception as? InvalidResponseCodeException)?.responseCode
                        if (code != null && code in 400..499) return androidx.media3.common.C.TIME_UNSET
                        return super.getRetryDelayMsFor(info)
                    }
                }
                val item = MediaItem.fromUri(Uri.parse(url))
                val source = if (hls) HlsMediaSource.Factory(http).setLoadErrorHandlingPolicy(policy)
                    .createMediaSource(item)
                else ProgressiveMediaSource.Factory(DefaultDataSource.Factory(this@Playback, http))
                    .setLoadErrorHandlingPolicy(policy).createMediaSource(item)
                val buffers = DefaultLoadControl.Builder()
                    .setBufferDurationsMs(4500, 12000, 250, 1200).build()
                val exo = ExoPlayer.Builder(this@Playback).setLoadControl(buffers).build()
                decoder = exo
                exo.setWakeMode(androidx.media3.common.C.WAKE_MODE_LOCAL)
                exo.addListener(this)
                exo.setMediaSource(source, resumeMs)
                exo.prepare()
            } catch (_: Exception) { broken("error") }
        }
        override fun onPlaybackStateChanged(state: Int) {
            if (state == Player.STATE_READY && triedDirect && triedHls) {
                preferHlsUntil = if (usingHls) SystemClock.elapsedRealtime() + 600000 else 0
            }
            if (this !== current) return
            when (state) {
                Player.STATE_READY -> if (wanted) resume() else sync()
                Player.STATE_BUFFERING -> sync()
                Player.STATE_ENDED -> when {
                    repeatMode == 1 -> { seek(0); resume() }
                    shuffle || index < queue.lastIndex || repeatMode == 2 -> step(1)
                    else -> { pause(); seek(0) }
                }
            }
        }
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (this !== current || !isPlaying) return
            endTransition()
            if (!recorded) {
                recorded = true
                library.played(song)
            }
            handler.removeCallbacks(preload)
            handler.postDelayed(preload, 450)
            sync()
        }
        override fun onPlayerError(error: PlaybackException) {
            val code = (error.cause as? InvalidResponseCodeException)?.responseCode
            val alternative = (!triedHls && stream?.has("hls") == true) ||
                (!triedDirect && stream?.has("url") == true)
            if (alternative && code != 429) {
                resumeMs = decoder?.currentPosition ?: 0
                release()
                chooseFormat(!usingHls)
                if (this === current) sync()
            } else if (!song.local && !retried && !recorded && this === current && !triedHls && code != 429) {
                retried = true
                triedDirect = false
                release()
                load()
            } else broken(when (code) {
                403 -> "unavailable"
                429 -> "rate-limited"
                else -> "error"
            })
        }
        private fun broken(key: String) {
            stream?.let { Music.invalidate(song, saver, it) }
            if (this === current) fail(key)
            else if (this === next) { next = null; release() }
        }
        fun release() {
            decoder?.removeListener(this)
            decoder?.release()
            decoder = null
        }
    }

    private fun prime() {
        val candidateAt = when {
            !active || !wanted || repeatMode == 1 -> null
            index < queue.lastIndex -> index + 1
            repeatMode == 2 || shuffle -> 0
            else -> null
        }
        val candidate = candidateAt?.let { queue.getOrNull(it) }
        if (candidate == null) {
            if (next != null) {
                next?.release()
                next = null
            }
            return
        }
        if (next?.song == candidate && next?.saver == library.saver) {
            next?.at = candidateAt
            return
        }
        next?.release()
        next = null
        if (!playing || queue.size < 2 || (!candidate.local && library.saver)) return
        next = Slot(candidate, library.saver).also { it.at = candidateAt }
        next?.load()
        Covers.prepare(this, candidate, library.saver)
    }

    fun queueChanged() {
        handler.removeCallbacks(preload)
        prime()
        changed?.invoke()
    }

    fun toggle() { if (playing || loading) pause() else resume() }

    private fun resume() {
        if (song == null) return
        if (!active) { play(queue, index); return }
        handler.removeCallbacks(expire)
        wanted = true
        resumeOnFocus = false
        if (ready && !playing) {
            if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                pause()
                return
            }
            player?.play()
        }
        sync()
    }

    private fun pause(transient: Boolean = false) {
        endTransition()
        wanted = false
        resumeOnFocus = transient
        player?.pause()
        if (!transient) audio.abandonAudioFocusRequest(focus)
        handler.removeCallbacks(expire)
        handler.postDelayed(expire, 5 * 60_000L)
        sync()
    }

    fun seek(ms: Int) {
        if (duration > 0) player?.seekTo(ms.coerceIn(0, duration).toLong())
        sync()
    }

    fun step(delta: Int) {
        if (queue.isEmpty()) return
        if (delta < 0 && position > 3000) { seek(0); return }
        play(queue, (index + delta + queue.size) % queue.size)
    }

    fun append(track: Song, playNext: Boolean = false) {
        if (queue.isEmpty()) play(listOf(track), 0)
        else {
            queue = queue.toMutableList().apply { add(if (playNext) index + 1 else size, track) }
            original = original?.plus(track)
            queueChanged()
        }
    }

    fun editUpcoming(from: Int, to: Int?) {
        if (from !in (index + 1)..queue.lastIndex) return
        if (to != null && to !in (index + 1)..queue.lastIndex) return
        queue = queue.toMutableList().apply {
            val item = removeAt(from)
            if (to != null) add(to, item) else original = original?.minus(item)
        }
        if (to != null && shuffle) original = queue
        queueChanged()
    }

    fun clearUpcoming() {
        queue = queue.take(index + 1)
        original = null
        queueChanged()
    }

    fun sleep(minutes: Int) {
        handler.removeCallbacks(timer)
        timerActive = minutes > 0
        if (timerActive) handler.postDelayed(timer, minutes * 60_000L)
    }

    private fun sync() {
        val track = song ?: return
        if (active) {
            val state = when {
                playing -> PlaybackState.STATE_PLAYING
                loading -> PlaybackState.STATE_BUFFERING
                else -> PlaybackState.STATE_PAUSED
            }
            session.setMetadata(MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, track.title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, track.artist)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, duration.toLong()).build())
            session.setPlaybackState(PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
                    PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_SKIP_TO_NEXT or
                    PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_STOP or PlaybackState.ACTION_PLAY_PAUSE)
                .setState(state, position.toLong(), if (playing) 1f else 0f).build())
            startForeground(8, notification(track))
        }
        changed?.invoke()
    }

    private fun notification(track: Song): Notification {
        fun control(action: String) = PendingIntent.getService(this, 0,
            Intent(this, Playback::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val busy = playing || loading
        return Notification.Builder(this, "music")
            .setContentTitle(track.title).setContentText(track.artist).setContentIntent(open)
            .setSmallIcon(R.drawable.ic_notification)
            .setOngoing(busy).setOnlyAlertOnce(true)
            .addAction(android.R.drawable.ic_media_previous, tr("previous"), control("previous"))
            .addAction(if (busy) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                tr(if (busy) "pause" else "play"), control("toggle"))
            .addAction(android.R.drawable.ic_media_next, tr("next"), control("next"))
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, tr("stop"), control("stop"))
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0,1,2))
            .build()
    }

    private fun fail(key: String) {
        Toast.makeText(this, tr(key), Toast.LENGTH_SHORT).show()
        retire()
    }

    private fun resetPlayer() {
        endTransition()
        handler.removeCallbacks(preload)
        handler.removeCallbacks(expire)
        wanted = false
        resumeOnFocus = false
        current?.release()
        next?.release()
        current = null
        next = null
    }

    private fun retire() {
        resetPlayer()
        sleep(0)
        audio.abandonAudioFocusRequest(focus)
        active = false
        session.isActive = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        changed?.invoke()
    }

    override fun onDestroy() {
        resetPlayer()
        handler.removeCallbacksAndMessages(null)
        unregisterReceiver(unplug)
        audio.abandonAudioFocusRequest(focus)
        session.release()
        super.onDestroy()
    }
}
