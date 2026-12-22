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
import java.util.concurrent.Executors
import java.util.concurrent.Future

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
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> if (playing) pause(transient = true)
                }
            }, handler).build()
    }
    private val unplug = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { pause() }
    }
    private val worker = Executors.newSingleThreadExecutor()
    // MediaPlayer keeps the CPU awake only while playing. Cover the gap between
    // releasing one track and starting the next, including its network request.
    private val transition by lazy {
        getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "vynl:next")
            .apply { setReferenceCounted(false) }
    }
    private fun endTransition() { if (transition.isHeld) transition.release() }
    private var pending: Future<*>? = null
    private var generation = 0
    private var player: MediaPlayer? = null
    private lateinit var session: MediaSession
    private val library by lazy { Library(this) }
    private var ready = false
    private var active = false
    private var wanted = false
    private val expire = Runnable { retire() }
    private val timer = Runnable { pause(); timerActive = false }
    var timerActive = false
        private set
    var changed: (() -> Unit)? = null
    var queue = emptyList<Song>()
        private set
    var index = 0
        private set
    val song get() = queue.getOrNull(index)
    val playing get() = ready && player?.isPlaying == true
    val loading get() = !ready && active && wanted
    val position get() = if (ready) player?.currentPosition ?: 0 else 0
    val duration get() = if (ready) player?.duration?.coerceAtLeast(0) ?: 0 else 0
    var shuffle = false
    var repeatMode = 0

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
        resetPlayer()
        queue = songs
        index = at
        wanted = true
        if (!active) {
            startForegroundService(Intent(this, Playback::class.java))
            active = true
            session.isActive = true
        }
        sync()
        val ticket = generation
        transition.acquire(30_000L)
        if (track.local) {
            prepare(track, track.id, null)
            return
        }
        val saver = library.saver
        pending = worker.submit {
            val answer = runCatching { Music.stream(track, saver) }
            handler.post {
                if (ticket != generation) return@post
                val stream = answer.getOrNull()
                val error = answer.exceptionOrNull()
                if (stream == null) fail(when {
                    error == null -> "unavailable"
                    error is HttpFailure && error.status == 429 -> "rate-limited"
                    error is HttpFailure && error.status in 400..499 -> "unavailable"
                    else -> "offline"
                })
                else prepare(track, stream.getString("url"), stream.getString("ua"))
            }
        }
    }

    private fun prepare(track: Song, url: String, ua: String?) {
        try {
            val mp = MediaPlayer()
            player = mp
            mp.setAudioAttributes(attrs)
            mp.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK)
            mp.setOnPreparedListener {
                if (player === it) {
                    ready = true
                    if (wanted) resume() else sync()
                }
            }
            mp.setOnErrorListener { broken, _, _ ->
                if (player === broken) fail("error")
                true
            }
            mp.setOnCompletionListener { finished ->
                if (player === finished) {
                    when {
                        repeatMode == 1 -> { seek(0); resume() }
                        shuffle || index < queue.lastIndex || repeatMode == 2 -> step(1)
                        else -> { pause(); seek(0) }
                    }
                }
            }
            if (track.local) mp.setDataSource(this, Uri.parse(url))
            else mp.setDataSource(this, Uri.parse(url), mapOf("User-Agent" to requireNotNull(ua)))
            mp.prepareAsync()
        } catch (_: Exception) { fail("error") }
    }

    fun toggle() { if (playing || loading) pause() else resume() }

    private fun resume() {
        val track = song ?: return
        if (!active) { play(queue, index); return }
        handler.removeCallbacks(expire)
        wanted = true
        resumeOnFocus = false
        if (ready && !playing) {
            if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                pause()
                return
            }
            player?.start()
            endTransition()
            library.played(track)
        }
        sync()
    }

    private fun pause(transient: Boolean = false) {
        endTransition()
        wanted = false
        resumeOnFocus = transient
        if (playing) player?.pause()
        if (!transient) audio.abandonAudioFocusRequest(focus)
        handler.removeCallbacks(expire)
        handler.postDelayed(expire, 5 * 60_000L)
        sync()
    }

    fun seek(ms: Int) {
        if (ready) player?.seekTo(ms.coerceIn(0, duration).toLong(), MediaPlayer.SEEK_CLOSEST)
        sync()
    }

    fun step(delta: Int) {
        if (queue.isEmpty()) return
        if (delta < 0 && position > 3000) { seek(0); return }
        val offset = if (shuffle && delta > 0 && queue.size > 1) (1 until queue.size).random() else delta
        play(queue, (index + offset + queue.size) % queue.size)
    }

    fun append(track: Song) {
        if (queue.isEmpty()) play(listOf(track), 0)
        else { queue = queue + track; changed?.invoke() }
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
            .setSmallIcon(android.R.drawable.ic_media_play)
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
        generation++
        pending?.cancel(true)
        handler.removeCallbacks(expire)
        ready = false
        resumeOnFocus = false
        player?.release()
        player = null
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
        worker.shutdownNow()
        handler.removeCallbacksAndMessages(null)
        unregisterReceiver(unplug)
        audio.abandonAudioFocusRequest(focus)
        session.release()
        super.onDestroy()
    }
}
