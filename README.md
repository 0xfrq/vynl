# Vynl

A small, audio-only mobile client derived from [Aeri](https://github.com/grapedjuice/ytm-rs/tree/6e67f0aea9128295ff818fbf3ec492e43b587427). This repository builds independently of the desktop app.

The shared Rust library handles the catalog and direct AAC stream selection. It briefly starts embedded QuickJS to parse the guest configuration. Android uses Media3 ExoPlayer to buffer the current song and prepare the next one. No external Node.js or yt-dlp installation is needed.

## Try it on Android

1. Open the [Android builds](https://github.com/0xfrq/vynl/actions/workflows/mobile.yml) and choose a successful run.
2. Download the **vynl-universal** artifact, extract the ZIP, and install **vynl-universal.apk**. It includes both ARM versions for Android 8 or later, including Android 11 Go. The ZIP includes the APK's SHA-256 checksum.
3. Find a song with Search, or select **Your Library** and **Open audio files** to play files from the phone. Tap the mini player to expand it.

For a smaller download, use `vynl-arm32` on devices that support `armeabi-v7a` or `vynl-arm64` on devices that support `arm64-v8a`. The universal APK lets Android select the right library automatically. All three are standalone APKs.

These test builds use a temporary Android debug key. All three APKs from the same build share a signature. If a newer build has a different signing certificate, Android requires uninstalling the previous build first. Uninstalling clears local likes, history and settings.

## Playback

Both apps support a queue, shuffle, repeat, data saver, local favorites, history, background audio and system media controls. Android also has a sleep timer, song radio, sharing, audio file selection and synchronized lyrics when available.

Audio playback uses guest access. Some songs and networks require sign-in, and the service may decline to provide a direct audio stream. Linking a Google account gives access to playlists and does not unlock restricted audio. A locally saved favorite stores song details only.

On Android, swipe the cover sideways to change songs or down to collapse the player. In Queue, drag the handles to reorder upcoming songs or tap a handle for move controls. Tap a timed lyric to seek. After you scroll the lyrics manually, automatic scrolling resumes after a short pause. Data saver disables automatic lookahead.

## YouTube Music on Android

Home shows YouTube Music’s shelves and mood filters in the order the service returns them. Tap a playlist, album or artist for its tracks, or **Load more** for the next page. Search suggests queries as you type and supports songs, albums, artists, playlists, community playlists and videos. You can also share a YouTube Music link to Vynl.

When YouTube Music accepts the Android session, Home shows its signed-in shelves. Otherwise **Your music** uses playlists from the connected channel, recent likes in the Music category and song radio. **Discover music** shows public recommendations. **YouTube Music Home** opens the official personalized feed using the account signed in there. Local plays and likes do not update your Google account history or likes.

Use **Sign in with Google** on Home after setting up the Android OAuth client below. Open **Your Library → YouTube Music playlists** for owned playlists and liked videos. **Saved in YouTube Music** opens the official library. YouTube Music’s catalog endpoints are unofficial and can reject a sign-in even when the YouTube Data API allows playlist access. Account access tokens stay in memory. Vynl requests artwork up to 1080 pixels for the current and upcoming tracks when data saver is off. Actual resolution depends on the source.

YouTube and imported playlists use the same full-screen player controls. Use the magnifying glass to find a song by title or artist, then tap a result to play from its original position. The shuffle button applies to the next selection. Imported playlists also include tools for finding missing songs and removing the local copy.

## Import from Spotify on Android

Open **Your Library → Import from Spotify** or share a playlist link from Spotify to Vynl. A public link uses the track list available in Spotify’s embedded preview, which can omit songs. For private playlists or a more complete list, choose **File** and select `Playlist1.json` or a ZIP from your [Spotify account data](https://support.spotify.com/us/article/understanding-your-data/). Choose a playlist and review the preview.

Tap **Import** to search YouTube Music by title and artist. Vynl saves matches on this device in playlist order. Tap an unmatched song to choose a result or **Retry** to look up the missing songs again. The import needs no Spotify sign-in and leaves the original playlist unchanged.

## Android accounts and sync

Open **Your Library → Accounts and sync → Set up accounts**. Both integrations need your own OAuth app registration. Use a stable signing key for subsequent builds.

1. Enable YouTube Data API v3 in Google Cloud, configure the consent screen, and register an Android OAuth client using the package and SHA-1 shown in Vynl. Add the account as a test user if needed. Return to Vynl and select **Sign in with Google**. The account menu opens your playlists and liked videos.
2. Register `http://127.0.0.1:43827/callback` in your Spotify developer app and allow the account to use that app. Enter the public Client ID in Vynl. Complete authorization in the browser and return to Vynl. The app uses PKCE and protects the refresh token using Android Keystore.
3. Choose **Link two playlists**, then select an existing editable playlist on each service. Repeat for each pair. Pairs are stored locally for the two accounts. Choose **Review all linked playlists** to compare them, or open one pair. Vynl sends track titles and artists to the other service to search for matches.
4. Check the destination for each suggested addition. Ambiguous matches start unchecked. Review skipped songs and confirm **Add selected** to update the remote playlists. Sync runs on demand and adds songs in both directions. Removing a song on only one side may cause it to be suggested again. Unlinking a pair leaves both playlists intact.

API permissions, quotas and playlist ownership can limit access. After a partial failure, run another review to check which additions remain. Disconnecting in Vynl clears local access. To revoke permissions, use each provider’s account settings.

Search suggestions, search, artist pages, radio and playback requests go to YouTube. New-release and genre lookups also ask the iTunes Search API for album metadata by artist. On Android, opening lyrics looks for word and line timing from Unison, NetEase Cloud Music, LRCLIB, and the Better Lyrics proxy used by Aeri. These requests can include the song title, artist, video ID, and duration. Local file names stay on the device.

## Check a change

The [device workflow](https://github.com/0xfrq/vynl/actions/workflows/smoke.yml) tests Android at two screen widths. It uses a generated local audio file to check playback after pressing Home and locking the screen, media buttons and automatic track advance. Live guest availability is reported separately. Screenshots and results are in the `emulator-check` artifact.

For Android unit tests run `gradle -p android :app:testDebugUnitTest`. To measure playback on a test device, build the native libraries, then run `gradle -p android -Pbenchmark :app:assembleDebug :app:assembleDebugAndroidTest`. Install both debug APKs and run `adb shell am instrument -w app.vynl.benchmark.test/app.vynl.Timing`. This plays three live tracks in a separate app and measures the time from the play or skip request to the first advancing position. A value of -1 means playback failed to start. Pass `-e mode panels` before the runner name to exercise the player, queue, and lyrics separately.

Other benchmark modes include `-e mode catalog` for live Home, category, search and collection checks, `-e mode art` for image resolution and load times, and `-e mode import` to match three tracks from a public Spotify preview without saving the playlist.

Run the [Android 11 install check](https://github.com/0xfrq/vynl/actions/workflows/install.yml) with a successful build's run ID to install the universal and ARM32 release APKs on a 32-bit emulator with ARM translation.

The [iOS workflow](https://github.com/0xfrq/vynl/actions/workflows/ios.yml) builds the SwiftUI app on an Apple silicon runner. It targets the iOS simulator. Installing on an iPhone requires Apple signing.

Run the shared library checks from `core/`.

```sh
cargo fmt --check
cargo clippy --locked --all-targets -- -D warnings
cargo test --locked
```

## License

GPL-3.0-only. See [LICENSE](LICENSE). Vynl is an unofficial client and is independent of YouTube and Google.
