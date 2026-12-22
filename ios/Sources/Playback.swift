import AVFoundation
import MediaPlayer
import SwiftUI

@MainActor
final class Playback: ObservableObject {
    @Published private(set) var queue: [Song] = []
    @Published private(set) var index = 0
    @Published private(set) var playing = false
    @Published private(set) var loading = false
    @Published private(set) var duration = 0.0
    @Published private(set) var position = 0.0
    @Published var shuffle = false
    @Published var repeatMode = 0
    @Published var error: String?
    @Published var liked = read("favorites")
    @Published var history = read("history")
    var song: Song? { queue.indices.contains(index) ? queue[index] : nil }
    private let audio = AVPlayer()
    private var task: Task<Void,Never>?
    private var progress: Any?
    private var end: NSObjectProtocol?
    private var status: NSKeyValueObservation?
    private var wantsPlayback = false
    private let resolve: (String, Bool) async throws -> URL

    init(resolve: @escaping (String, Bool) async throws -> URL = { id, saver in
        try await Music.shared.stream(id, saver: saver)
    }) {
        self.resolve = resolve
        let center = MPRemoteCommandCenter.shared()
        center.playCommand.addTarget { [weak self] _ in Task { @MainActor in self?.resume() }; return .success }
        center.pauseCommand.addTarget { [weak self] _ in Task { @MainActor in self?.pause() }; return .success }
        center.nextTrackCommand.addTarget { [weak self] _ in Task { @MainActor in self?.step(1) }; return .success }
        center.previousTrackCommand.addTarget { [weak self] _ in Task { @MainActor in self?.step(-1) }; return .success }
        center.changePlaybackPositionCommand.addTarget { [weak self] event in
            guard let change = event as? MPChangePlaybackPositionCommandEvent else { return .commandFailed }
            Task { @MainActor in self?.seek(change.positionTime) }
            return .success
        }
        progress = audio.addPeriodicTimeObserver(forInterval: CMTime(value: 1, timescale: 2), queue: .main) { [weak self] time in
            MainActor.assumeIsolated {
                guard let self, time.seconds.isFinite else { return }
                self.position = time.seconds
                let duration = self.audio.currentItem?.duration.seconds ?? 0
                if duration.isFinite && self.duration != duration { self.duration = duration; self.sync() }
                let running = self.audio.rate > 0
                if self.playing != running { self.playing = running; self.sync() }
            }
        }
    }

    private static func read(_ key: String) -> [Song] {
        (try? JSONDecoder().decode([Song].self, from: UserDefaults.standard.data(forKey: key) ?? Data())) ?? []
    }

    func toggleLike(_ track: Song) {
        if liked.contains(where: { $0.id == track.id }) { liked.removeAll { $0.id == track.id } }
        else { liked.insert(track, at: 0) }
        UserDefaults.standard.set(try? JSONEncoder().encode(liked), forKey: "favorites")
    }

    func play(_ songs: [Song], _ at: Int) {
        guard songs.indices.contains(at) else { return }
        task?.cancel()
        if let end { NotificationCenter.default.removeObserver(end) }
        status = nil
        audio.replaceCurrentItem(with: nil)
        queue = songs
        index = at
        position = 0
        duration = 0
        wantsPlayback = true
        loading = true
        playing = false
        error = nil
        let track = songs[at]
        task = Task {
            do {
                let url = try await resolve(track.id, UserDefaults.standard.bool(forKey: "saver"))
                try Task.checkCancellation()
                let item = AVPlayerItem(url: url)
                item.preferredForwardBufferDuration = 12
                end = NotificationCenter.default.addObserver(forName: .AVPlayerItemDidPlayToEndTime, object: item, queue: .main) { [weak self] _ in
                    guard let self else { return }
                    if self.repeatMode == 1 { self.seek(0); self.resume() }
                    else if self.shuffle || self.index + 1 < self.queue.count || self.repeatMode == 2 { self.step(1) }
                    else { self.pause(); self.seek(0) }
                }
                status = item.observe(\.status, options: [.new]) { [weak self] current, _ in
                    Task { @MainActor in
                        guard let self, self.audio.currentItem === current else { return }
                        if current.status == .failed { self.loading = false; self.pause(); self.error = "error" }
                        if current.status == .readyToPlay {
                            self.loading = false
                            self.history = [track] + self.history.filter { $0.id != track.id }.prefix(49)
                            UserDefaults.standard.set(try? JSONEncoder().encode(self.history), forKey: "history")
                        }
                    }
                }
                audio.replaceCurrentItem(with: item)
                if wantsPlayback { resume() }
            } catch {
                if !Task.isCancelled { loading = false; self.error = "unavailable" }
            }
        }
    }

    func step(_ delta: Int) {
        guard !queue.isEmpty else { return }
        let offset = shuffle && delta > 0 && queue.count > 1 ? Int.random(in: 1..<queue.count) : delta
        play(queue, (index + offset + queue.count) % queue.count)
    }

    func toggle() { if playing || (loading && wantsPlayback) { pause() } else { resume() } }
    func resume() {
        if audio.currentItem == nil || audio.currentItem?.status == .failed { play(queue,index); return }
        let session = AVAudioSession.sharedInstance()
        do {
            try session.setCategory(.playback)
            try session.setActive(true)
            wantsPlayback = true
            audio.play()
            playing = true
            sync()
        } catch { self.error = "error" }
    }
    func pause() { audio.pause(); wantsPlayback = false; playing = false; sync() }
    func seek(_ seconds: Double) {
        audio.seek(to: CMTime(seconds: seconds, preferredTimescale: 600))
        position = seconds
        sync()
    }
    private func sync() {
        guard let song else { return }
        MPNowPlayingInfoCenter.default().nowPlayingInfo = [
            MPMediaItemPropertyTitle: song.title, MPMediaItemPropertyArtist: song.artist,
            MPMediaItemPropertyPlaybackDuration: duration, MPNowPlayingInfoPropertyElapsedPlaybackTime: position,
            MPNowPlayingInfoPropertyPlaybackRate: playing ? 1.0 : 0.0
        ]
    }
}
