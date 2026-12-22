package app.vynl

import android.app.*
import android.content.*
import android.graphics.Bitmap
import android.os.*
import android.provider.MediaStore
import android.view.*
import android.widget.TextView
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

// No music account or test hooks in the shipping app. Drive the real views and system decoder.
class Smoke : Instrumentation() {
    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); start() }
    private lateinit var activity: Activity
    private lateinit var player: Playback
    private fun shell(cmd: String) {
        ParcelFileDescriptor.AutoCloseInputStream(uiAutomation.executeShellCommand(cmd)).use { it.readBytes() }
    }
    private fun background(result: Bundle) {
        val power = targetContext.getSystemService(PowerManager::class.java)
        val lock = targetContext.getSystemService(KeyguardManager::class.java)
        fun advancing(condition: () -> Boolean) {
            var start = 0
            runOnMainSync { start = player.position }
            waitUntil { condition() && player.playing && player.position >= start + 2500 }
        }
        shell("input keyevent KEYCODE_HOME")
        advancing { !activity.hasWindowFocus() }
        result.putString("homePlayback", "passed")
        try {
            shell("input keyevent KEYCODE_SLEEP")
            advancing { !power.isInteractive && lock.isKeyguardLocked }
            result.putString("screenOffPlayback", "passed")
            result.putString("keyguard", lock.isKeyguardLocked.toString())
            shell("cmd media_session dispatch pause")
            waitUntil { !player.playing }
            shell("cmd media_session dispatch play")
            advancing { !power.isInteractive }
            shell("cmd media_session dispatch next")
            waitUntil { player.playing && player.index == 1 }
            result.putString("backgroundControls", "passed")
            runOnMainSync {
                player.repeatMode = 0
                player.shuffle = false
                player.play(player.queue, 0)
            }
            waitUntil { player.playing && player.duration > 0 }
            runOnMainSync { player.seek(player.duration - 1200) }
            waitUntil { !power.isInteractive && player.index == 1 && player.playing && player.position > 500 }
            result.putString("screenOffAdvance", "passed")
            shell("cmd media_session dispatch pause")
        } finally {
            shell("input keyevent KEYCODE_WAKEUP")
            shell("wm dismiss-keyguard")
        }
    }
    private fun capture(name: String) {
        waitForIdleSync()
        Thread.sleep(400)
        val bmp = requireNotNull(uiAutomation.takeScreenshot())
        File(targetContext.cacheDir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG,100,it) }
        bmp.recycle()
    }
    private fun views(v: View): Sequence<View> = sequence {
        yield(v)
        if (v is ViewGroup) for (i in 0 until v.childCount) yieldAll(views(v.getChildAt(i)))
    }
    private fun click(name: String) {
        var clicked = false
        runOnMainSync {
            val all = views(activity.window.decorView)
            var v = all.firstOrNull { it.contentDescription == name && it.isClickable }
                ?: all.lastOrNull { (it as? TextView)?.text?.toString() == name }
            while (v != null && !v.isClickable) v = v.parent as? View
            clicked = v?.performClick() == true
        }
        check(clicked) { "No action for $name" }
        waitForIdleSync()
    }
    private fun waitUntil(test: () -> Boolean) {
        repeat(100) {
            var ok = false
            runOnMainSync { ok = test() }
            if (ok) return
            Thread.sleep(100)
        }
        error("Timed out waiting for playback")
    }

    private fun fixture(): Song {
        val resolver = targetContext.contentResolver
        val uri = requireNotNull(resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME,"vynl-test.wav")
            put(MediaStore.Audio.Media.MIME_TYPE,"audio/wav")
        }))
        val size = 16000 * 60
        val wav = ByteBuffer.allocate(size+44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(size+36); put("WAVEfmt ".toByteArray())
            putInt(16); putShort(1); putShort(1); putInt(8000); putInt(16000)
            putShort(2); putShort(16); put("data".toByteArray()); putInt(size)
        }
        requireNotNull(resolver.openOutputStream(uri)).use { it.write(wav.array()) }
        return Song(uri.toString(),"Playback test","Local audio","")
    }

    override fun onStart() {
        val result = Bundle()
        try {
            check(Lyrics.parse("[ar:Test]\n[01:02.45][00:12.3]Line").map { it.ms } == listOf(12300,62450))
            val test = fixture()
            val library = Library(targetContext)
            library.save("favorites",emptyList())
            library.save("history",emptyList())
            activity = startActivitySync(Intent(targetContext,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            val latch = CountDownLatch(1)
            val connection = object : ServiceConnection {
                override fun onServiceConnected(n: ComponentName,b: IBinder) {
                    player = (b as Playback.Link).service
                    latch.countDown()
                }
                override fun onServiceDisconnected(n: ComponentName) {}
            }
            targetContext.bindService(Intent(targetContext,Playback::class.java),connection,Context.BIND_AUTO_CREATE)
            check(latch.await(8,TimeUnit.SECONDS))
            Thread.sleep(6000)
            capture("home")
            // Public catalog availability varies by runner. Keep the offline checks deterministic.
            val candidates = runCatching { Music.browse("search:jazz").take(3) }.getOrDefault(emptyList())
            var serviceRejected = false
            val remote = candidates.firstOrNull { song ->
                if (serviceRejected) return@firstOrNull false
                // Never put stream URLs, visitor data or the server's message in CI logs.
                runCatching {
                    val body = Music.playerResponse(song.id)
                    val status = org.json.JSONObject(body).optJSONObject("playabilityStatus")?.optString("status")
                    val safe = status?.takeIf { it.matches(Regex("[A-Z_]{1,40}")) } ?: "UNKNOWN"
                    result.putString("catalogStatus",safe)
                    Core.run("stream","auto",body) != "null"
                }.getOrElse {
                    if (it is HttpFailure) {
                        result.putString("catalogStatus", "HTTP " + it.status)
                        serviceRejected = true
                    } else result.putString("catalogStatus",it.javaClass.simpleName)
                    false
                }
            }
            if (remote != null) {
                runOnMainSync { player.play(listOf(remote), 0) }
                val started = runCatching { waitUntil { player.playing && player.position > 250 } }.isSuccess
                result.putString("liveStream", if (started) "playing" else "unavailable")
                if (started) {
                    shell("input keyevent KEYCODE_SLEEP")
                    try {
                        var start = 0
                        runOnMainSync { start = player.position }
                        waitUntil { player.playing && player.position > start + 2500 &&
                            !targetContext.getSystemService(PowerManager::class.java).isInteractive }
                        result.putString("liveScreenOff", "passed")
                    } finally {
                        shell("input keyevent KEYCODE_WAKEUP")
                        shell("wm dismiss-keyguard")
                    }
                }
                runOnMainSync { if (player.playing || player.loading) player.toggle() }
                Thread.sleep(800)
            } else result.putString("liveStream", if (candidates.isEmpty()) "no results" else "no direct audio")
            click(Core.tr("search"))
            capture("search")
            click(Core.tr("library"))
            capture("library")
            runOnMainSync { player.play(listOf(test,test.copy(title="Test two")),0) }
            waitUntil { player.playing && player.position > 100 }
            click(Core.tr("like"))
            check(library.songs("favorites").size == 1)
            click("Playback test")
            capture("player")
            click(Core.tr("pause"))
            waitUntil { !player.playing }
            click(Core.tr("play"))
            waitUntil { player.playing }
            click(Core.tr("next"))
            waitUntil { player.playing && player.index == 1 }
            click(Core.tr("previous"))
            waitUntil { player.playing && player.index == 0 }
            click(Core.tr("shuffle"))
            click(Core.tr("repeat-off"))
            runOnMainSync { player.seek(6000) }
            waitUntil { player.shuffle && player.repeatMode == 1 && player.position >= 5500 }
            click(Core.tr("back"))
            background(result)
            targetContext.unbindService(connection)
            targetContext.contentResolver.delete(android.net.Uri.parse(test.id),null,null)
            result.putString("checks","passed")
            finish(Activity.RESULT_OK,result)
        } catch (e: Throwable) {
            android.util.Log.e("Vynl","Smoke test",e)
            result.putString("failure",e.stackTraceToString())
            finish(Activity.RESULT_CANCELED,result)
        }
    }
}
