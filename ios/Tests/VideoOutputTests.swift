import AVFoundation
import XCTest
@testable import QueuePlayer

final class VideoOutputTests: XCTestCase {
  func testVideoOutputFollowsTrackAndEngineChanges() async throws {
    let player = TrackPlayer()
    let video = TrackItem(
      id: nil, url: "file:///movie.mp4", title: nil, artist: nil, album: nil,
      duration: nil, artworkUrl: nil, extras: nil,
      replayGainTrackGain: nil, replayGainTrackPeak: nil,
      replayGainAlbumGain: nil, replayGainAlbumPeak: nil, isVideo: true, isLive: false)
    await player.onPlayerQueue {
      var output: AVPlayer?
      let id = player.videoOutputListeners.add { output = $0 }
      defer { player.videoOutputListeners.remove(id: id) }
      _ = player.queueState.replaceAll([video, PlayerFixtures.track(id: "audio", url: "file:///audio.mp3")])
      player.currentTrackIndex = 0
      let first = GaplessEngine(allowsExternalPlayback: false)
      player.engine = first
      XCTAssertTrue(output === first.player)
      player.currentTrackIndex = 1
      XCTAssertNil(output)
      player.currentTrackIndex = 0
      XCTAssertTrue(output === first.player)
      let second = GaplessEngine(allowsExternalPlayback: false)
      player.engine = second
      XCTAssertTrue(output === second.player)
      first.release()
      second.release()
      player.engine = nil
      XCTAssertNil(output)
    }
    _ = try await player.destroy().await()
  }
}
