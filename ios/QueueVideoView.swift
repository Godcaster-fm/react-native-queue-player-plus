import AVFoundation
import UIKit

internal extension TrackPlayer {
  /// Called on playerQueue; UI listeners hop to main with this snapshot.
  func refreshVideoOutput() {
    refreshExternalPlaybackPolicy()
    guard !videoOutputListeners.isEmpty else { return }
    let output: AVPlayer?
    if tracks.indices.contains(currentTrackIndex), tracks[currentTrackIndex].isVideo == true {
      output = (engine as? CrossfadeEngine)?.videoPlayer ?? (engine as? GaplessEngine)?.player
    } else {
      output = nil
    }
    videoOutputListeners.forEach { $0(output) }
  }
}

final class QueueVideoView: HybridQueueVideoViewSpec {
  private let videoView = QueueVideoSurface()
  var view: UIView { videoView }
  var player: (any HybridTrackPlayerSpec)? {
    didSet { videoView.owner = player as? TrackPlayer }
  }
}

private final class QueueVideoSurface: UIView {
  override class var layerClass: AnyClass { AVPlayerLayer.self }
  private var playerLayer: AVPlayerLayer { layer as! AVPlayerLayer }
  weak var owner: TrackPlayer? { didSet { reconnect() } }
  private var dispose: (() -> Void)?
  private var generation = 0

  override init(frame: CGRect) {
    super.init(frame: frame)
    backgroundColor = .black
    playerLayer.videoGravity = .resizeAspect
    NotificationCenter.default.addObserver(
      self, selector: #selector(applicationVisibilityChanged),
      name: UIApplication.didEnterBackgroundNotification, object: nil)
    NotificationCenter.default.addObserver(
      self, selector: #selector(applicationVisibilityChanged),
      name: UIApplication.didBecomeActiveNotification, object: nil)
  }

  required init?(coder: NSCoder) { fatalError("init(coder:) is not supported") }

  override func didMoveToWindow() {
    super.didMoveToWindow()
    reconnect()
  }

  @objc private func applicationVisibilityChanged() { reconnect() }

  private func reconnect() {
    generation += 1
    dispose?()
    dispose = nil
    playerLayer.player = nil
    // Detach the video layer in the background so existing audio playback
    // can continue under the library's background audio session.
    guard window != nil, UIApplication.shared.applicationState != .background,
          let owner else { return }
    let token = generation
    let id = owner.videoOutputListeners.add { [weak self] output in
      DispatchQueue.main.async { [weak self] in
        guard let self, self.generation == token, self.window != nil else { return }
        if self.playerLayer.player !== output { self.playerLayer.player = output }
      }
    }
    dispose = { [weak owner] in owner?.videoOutputListeners.remove(id: id) }
    owner.playerQueue.async { [weak owner] in owner?.refreshVideoOutput() }
  }

  deinit {
    dispose?()
    NotificationCenter.default.removeObserver(self)
  }
}
