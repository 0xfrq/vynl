package app.vynl

import org.junit.Assert.*
import org.junit.Test

class SpotifyAccessTest {
    @Test fun separatesProfileAndPlaylistDenials() {
        assertEquals("spotify-premium", spotifyFailure(403, true, false, "Premium required"))
        assertEquals("spotify-users", spotifyFailure(403, true, false, "User may not be registered"))
        assertEquals("spotify-profile", spotifyFailure(403, true, false, ""))
        assertNull(spotifyFailure(403, false, false, ""))
    }

    @Test fun treatsOnlyExpiredSessionsAsReconnects() {
        assertEquals("spotify-reconnect", spotifyFailure(400, false, true, "invalid_grant"))
        assertEquals("spotify-reconnect", spotifyFailure(401, true, false, ""))
        assertNull(spotifyFailure(429, true, false, ""))
        assertNull(spotifyFailure(400, false, false, ""))
    }
}
