package app.vynl

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import app.vynl.Core.tr
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import org.json.JSONObject
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.net.ssl.HttpsURLConnection

private const val TOKEN = "https://accounts.spotify.com/api/token"
const val REDIRECT = "http://127.0.0.1:43827/callback"
const val GOOGLE_REQUEST = 490
const val SPOTIFY_DASHBOARD = "https://developer.spotify.com/dashboard"
private const val SPOTIFY_API = "https://api.spotify.com/v1/"

class SpotifyAccess(val key: String) : IOException()

// A successful OAuth callback can still be followed by a rejected profile request.
fun spotifyFailure(status: Int, profile: Boolean, renewal: Boolean, detail: String): String? {
    if (status == 403) {
        if (detail.contains("premium", ignoreCase = true)) return "spotify-premium"
        if (detail.contains("user may not be registered", ignoreCase = true) ||
            detail.contains("allowlist", ignoreCase = true)) return "spotify-users"
        if (profile) return "spotify-profile"
    }
    if ((status == 400 && renewal) || (status == 401 && profile)) return "spotify-reconnect"
    return null
}

private fun encode(bytes: ByteArray) =
    Base64.encodeToString(bytes, Base64.NO_WRAP or Base64.NO_PADDING or Base64.URL_SAFE)
private fun form(values: Map<String, String>) =
    values.entries.joinToString("&") { it.key + "=" + Uri.encode(it.value) }

private fun request(url: String, token: String? = null, body: String? = null): JSONObject {
    if (Thread.currentThread().isInterrupted) throw InterruptedException()
    val connection = URL(url).openConnection() as HttpsURLConnection
    try {
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 8000
        connection.readTimeout = 14000
        if (token != null) connection.setRequestProperty("Authorization", "Bearer $token")
        if (body != null) {
            connection.doOutput = true
            connection.setRequestProperty("Content-Type",
                if (url == TOKEN) "application/x-www-form-urlencoded" else "application/json")
            connection.outputStream.use { it.write(body.toByteArray()) }
        }
        val status = connection.responseCode
        if (status !in 200..299) {
            if (url == TOKEN || url.startsWith(SPOTIFY_API)) {
                // Only classify provider errors. Never pass the response body to the UI or logs.
                val detail = if (status == 403) runCatching {
                    connection.errorStream?.bufferedReader()?.use { reader ->
                        val buffer = CharArray(4096)
                        String(buffer, 0, reader.read(buffer).coerceAtLeast(0))
                    }
                }.getOrNull().orEmpty() else ""
                val key = spotifyFailure(status, url == SPOTIFY_API + "me",
                    url == TOKEN && body?.contains("grant_type=refresh_token") == true, detail)
                if (key != null) throw SpotifyAccess(key)
            }
            throw HttpFailure(status)
        }
        val data = connection.inputStream.bufferedReader().use { it.readText() }
        return if (data.isBlank()) JSONObject() else JSONObject(data)
    } finally { connection.disconnect() }
}

class Accounts(private val activity: Activity) {
    val store = activity.getSharedPreferences("accounts", Context.MODE_PRIVATE)
    val clientId get() = store.getString("client", "").orEmpty()
    val googleName get() = store.getString("googleName", "").orEmpty()
    val avatar get() = store.getString("avatar", "").orEmpty()
    val session get() = googleToken.takeIf { verified && it.isNotBlank() && System.currentTimeMillis() < googleExpiry }
    val spotifyName get() = store.getString("spotifyName", "").orEmpty()
    val spotifyPending get() = spotifyName.isEmpty() && store.contains("refresh") && clientId.isNotEmpty()
    val dashboard get() = if (clientId.matches(Regex("[a-zA-Z0-9]{32}")))
        "$SPOTIFY_DASHBOARD/$clientId" else SPOTIFY_DASHBOARD
    val linkKey get() = "pairs/" + store.getString("googleId", "") + "/" + store.getString("spotifyId", "")
    @Volatile private var googleToken = ""
    @Volatile private var verified = false
    private var authorization = 0
    private var googleExpiry = 0L
    private var spotifyToken = ""
    private var spotifyExpiry = 0L
    private var resumeGoogle: (() -> Unit)? = null
    @Volatile private var callback: ServerSocket? = null

    fun authorize(onError: (Int?) -> Unit, interactive: Boolean = true, done: () -> Unit) {
        val ticket = ++authorization
        if (googleToken.isNotEmpty() && System.currentTimeMillis() < googleExpiry) return done()
        resumeGoogle = done
        fun fail(error: Throwable) {
            if (ticket != authorization) return
            resumeGoogle = null
            onError((error as? ApiException)?.statusCode)
        }
        val request = AuthorizationRequest.builder().setRequestedScopes(
            listOf(Scope("https://www.googleapis.com/auth/youtube.force-ssl"))
        ).build()
        Identity.getAuthorizationClient(activity).authorize(request)
            .addOnSuccessListener(activity) { result ->
                if (ticket != authorization) return@addOnSuccessListener
                runCatching {
                    if (result.hasResolution()) {
                        if (!interactive) { resumeGoogle = null; return@runCatching }
                        activity.startIntentSenderForResult(requireNotNull(result.pendingIntent).intentSender,
                            GOOGLE_REQUEST, null, 0, 0, 0)
                    } else accept(requireNotNull(result.accessToken))
                }.onFailure(::fail)
            }.addOnFailureListener(activity) { fail(it) }
    }

    private fun accept(token: String) {
        verified = false
        googleToken = token
        googleExpiry = System.currentTimeMillis() + 3000000
        val resume = resumeGoogle
        resumeGoogle = null
        resume?.invoke()
    }

    fun googleResult(intent: Intent?, onError: (Int?) -> Unit, fallback: () -> Unit) {
        val token = runCatching {
            val result = Identity.getAuthorizationClient(activity).getAuthorizationResultFromIntent(requireNotNull(intent))
            requireNotNull(result.accessToken)
        }.getOrElse {
            resumeGoogle = null
            onError((it as? ApiException)?.statusCode)
            return
        }
        // Activity recreation can clear the pending navigation while the chooser is open.
        if (resumeGoogle == null) resumeGoogle = fallback
        accept(token)
    }

    fun google(path: String, body: JSONObject? = null): JSONObject {
        check(googleToken.isNotEmpty())
        return try {
            request("https://youtube.googleapis.com/youtube/v3/$path", googleToken, body?.toString())
        } catch (error: HttpFailure) {
            if (error.status == 401) googleToken = ""
            throw error
        }
    }

    fun identifyGoogle(expectedId: String? = null) {
        val token = googleToken
        val user = google("channels?part=id,snippet&mine=true").getJSONArray("items").getJSONObject(0)
        val profile = user.getJSONObject("snippet")
        val icon = profile.optJSONObject("thumbnails")?.optJSONObject("medium")?.optString("url").orEmpty()
        synchronized(this) {
            check(token.isNotBlank() && token == googleToken)
            val id = user.getString("id")
            if (expectedId != null && id != expectedId) {
                googleToken = ""
                error("Account changed")
            }
            store.edit().putString("googleId", id).putString("avatar", icon)
                .putString("googleName", profile.getString("title")).apply()
            verified = true
        }
    }

    private fun key(): SecretKey {
        val name = "vynl.spotify"
        val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keys.getKey(name, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(name, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }

    private fun tokens(id: String, fields: Map<String, String>) {
        val result = request(TOKEN, body = form(fields + ("client_id" to id)))
        if (result.has("refresh_token")) {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key())
            val bytes = cipher.doFinal(result.getString("refresh_token").toByteArray())
            store.edit().putString("client", id).putString("refresh", encode(cipher.iv + bytes)).apply()
        }
        spotifyToken = result.getString("access_token")
        spotifyExpiry = System.currentTimeMillis() + (result.getLong("expires_in") - 90) * 1000
    }

    fun spotify(path: String, body: JSONObject? = null): JSONObject {
        if (spotifyToken.isEmpty() || System.currentTimeMillis() >= spotifyExpiry) {
            val data = Base64.decode(store.getString("refresh", "")!!, Base64.URL_SAFE)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data, 0, 12))
            val refresh = String(cipher.doFinal(data, 12, data.size - 12))
            tokens(clientId, mapOf("grant_type" to "refresh_token", "refresh_token" to refresh))
        }
        return try {
            request(SPOTIFY_API + path, spotifyToken, body?.toString())
        } catch (error: SpotifyAccess) {
            if (error.key == "spotify-reconnect") spotifyToken = ""
            throw error
        } catch (error: HttpFailure) {
            if (error.status == 401) spotifyToken = ""
            throw error
        }
    }

    fun loginSpotify(id: String) {
        require(id.matches(Regex("[a-zA-Z0-9]{32}")))
        val rng = SecureRandom()
        val verifier = encode(ByteArray(48).also(rng::nextBytes))
        val state = encode(ByteArray(32).also(rng::nextBytes))
        val challenge = encode(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
        val url = "https://accounts.spotify.com/authorize?" + form(mapOf(
            "response_type" to "code", "client_id" to id, "redirect_uri" to REDIRECT,
            "code_challenge" to challenge, "code_challenge_method" to "S256", "state" to state,
            "scope" to "playlist-read-private playlist-read-collaborative playlist-modify-private playlist-modify-public"
        ))
        val server = ServerSocket(43827, 1, InetAddress.getByName("127.0.0.1"))
        callback = server
        try {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            server.soTimeout = 180000
            Music.main.post {
                if (activity.isDestroyed || runCatching {
                    activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                }.isFailure) server.close()
            }
            val code = server.accept().use { socket ->
                socket.soTimeout = 5000
                val line = socket.getInputStream().bufferedReader().readLine() ?: throw IOException()
                require(line.length < 8192 && line.startsWith("GET /callback?"))
                val uri = Uri.parse(line.substringAfter(' ').substringBefore(' '))
                require(uri.getQueryParameter("state") == state)
                val message = tr("return-app")
                socket.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Type: text/plain; charset=utf-8\r\n" +
                    "Cache-Control: no-store\r\nConnection: close\r\n\r\n$message").toByteArray())
                requireNotNull(uri.getQueryParameter("code"))
            }
            tokens(id, mapOf("grant_type" to "authorization_code", "code" to code,
                "redirect_uri" to REDIRECT, "code_verifier" to verifier))
            identifySpotify()
        } finally { server.close(); callback = null }
    }

    fun identifySpotify() {
        val profile = spotify("me")
        val id = profile.getString("id")
        val name = if (profile.isNull("display_name")) id else profile.getString("display_name").ifBlank { id }
        store.edit().putString("spotifyId", id).putString("spotifyName", name).apply()
    }

    fun cancel() { callback?.close() }

    @Synchronized fun disconnect(google: Boolean) {
        if (google) {
            authorization++
            verified = false
            resumeGoogle = null
            googleToken = ""
            store.edit().remove("googleId").remove("googleName").remove("avatar").apply()
        } else {
            spotifyToken = ""
            store.edit().remove("spotifyId").remove("spotifyName").remove("refresh").apply()
        }
    }
}
