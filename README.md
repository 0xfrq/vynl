# Vynl

A small, audio-only mobile client derived from [Aeri](https://github.com/grapedjuice/ytm-rs/tree/6e67f0aea9128295ff818fbf3ec492e43b587427). This repository builds independently of the desktop app.

The shared Rust library handles the catalog and direct AAC stream selection. It briefly starts embedded QuickJS to parse the guest configuration. The phone handles networking, audio decoding, playback controls and the interface. No external Node.js or yt-dlp installation is needed.

## Try it on Android

1. Open the [Android builds](https://github.com/0xfrq/vynl/actions/workflows/mobile.yml) and choose a successful run.
2. Download the **vynl-universal** artifact, extract the ZIP, and install **vynl-universal.apk**. It includes both ARM versions for Android 8 or later, including Android 11 Go. The ZIP includes the APK's SHA-256 checksum.
3. Find a song with Search, or select **Your Library** and **Open audio files** to play files from the phone. Tap the mini player to expand it.

For a smaller download, use `vynl-arm32` on devices that support `armeabi-v7a` or `vynl-arm64` on devices that support `arm64-v8a`. The universal APK lets Android select the right library automatically. All three are standalone APKs.

These test builds use a temporary Android debug key. All three APKs from the same build share a signature. If a newer build has a different signing certificate, Android requires uninstalling the previous build first. Uninstalling clears local likes, history and settings.

## Playback

Both apps support a queue, shuffle, repeat, data saver, local favorites, history, background audio and system media controls. Android also has a sleep timer, song radio, sharing, audio file selection and synchronized lyrics when available.

Vynl uses guest access. Some songs and networks require sign-in, and the service may decline to provide a direct audio stream. Google account sync and offline downloads are not included. A locally saved favorite stores song details, not a copy of the audio.

Search and playback requests go to YouTube. On Android, opening lyrics sends the song title and artist to LRCLIB. Local file names stay on the device.

## Check a change

The [device workflow](https://github.com/0xfrq/vynl/actions/workflows/smoke.yml) tests Android at two screen widths. It uses a generated local audio file to check playback after pressing Home and locking the screen, media buttons and automatic track advance. Live guest availability is reported separately. Screenshots and results are in the `emulator-check` artifact.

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
