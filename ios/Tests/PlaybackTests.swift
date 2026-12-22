import AVFoundation
import UIKit
import XCTest
@testable import Vynl

final class PlaybackTests: XCTestCase {
    // Generate a local track so a catalog outage cannot hide an audio session regression.
    private func writeTrack(_ url: URL) throws {
        let format = try XCTUnwrap(AVAudioFormat(standardFormatWithSampleRate: 16000, channels: 1))
        let file = try AVAudioFile(forWriting: url, settings: format.settings)
        let pcm = try XCTUnwrap(AVAudioPCMBuffer(pcmFormat: format, frameCapacity: 16000 * 40))
        pcm.frameLength = pcm.frameCapacity
        let channel = try XCTUnwrap(pcm.floatChannelData?[0])
        for n in 0..<Int(pcm.frameLength) {
            channel[n] = 0.01 * sin(Float(n) * 0.17)
        }
        try file.write(from: pcm)
    }

    @MainActor
    func testPlaybackContinuesInSettings() async throws {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("playback.caf")
        defer { try? FileManager.default.removeItem(at: url) }
        try writeTrack(url)
        let player = Playback { _, _ in url }
        defer { player.pause() }
        player.play([Song(id: "test", title: "Fixture", artist: "", art: "")], 0)
        for _ in 0..<100 {
            if player.position > 0.3 { break }
            try await Task.sleep(nanoseconds: 100_000_000)
        }
        XCTAssertGreaterThan(player.position, 0.3)
        XCTAssertEqual(AVAudioSession.sharedInstance().category, .playback)
        let app = UIApplication.shared
        let opened = await app.open(URL(string: UIApplication.openSettingsURLString)!)
        XCTAssertTrue(opened)
        for _ in 0..<60 {
            if app.applicationState == .background { break }
            try await Task.sleep(nanoseconds: 100_000_000)
        }
        XCTAssertEqual(app.applicationState, .background)
        let start = player.position
        try await Task.sleep(nanoseconds: 4_000_000_000)
        XCTAssertEqual(app.applicationState, .background)
        XCTAssertTrue(player.playing)
        XCTAssertGreaterThan(player.position - start, 2.0)
    }
}
