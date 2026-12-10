import AVFoundation
import AVKit
import UIKit

/// Display metadata for AirPlay external playback.
///
/// With `PlayerConfig.allowsExternalPlayback` on, iOS hands the item's URL to
/// the AirPlay receiver, which plays it itself. What the receiver shows comes
/// from `AVPlayerItem.externalMetadata`, not from `MPNowPlayingInfoCenter`, so
/// the lock-screen dictionary alone leaves the receiver with no title or art.
/// This stamps the same title / artist / album / artwork on the item.
enum ExternalPlaybackMetadata {

  /// Longest edge of the artwork sent to the receiver. Keeps a multi-MB
  /// source image from riding along with every item.
  private static let maxArtworkEdge: CGFloat = 1024

  /// Whether `track` is handed to an AirPlay receiver to play itself. Video
  /// always is, whatever `PlayerConfig.allowsExternalPlayback` says: streaming
  /// only the audio to the receiver would leave the picture on the phone.
  static func usesExternalPlayback(_ track: TrackItem?, config: PlayerConfig) -> Bool {
    config.allowsExternalPlayback == true || track?.isVideo == true
  }

  /// Replace the text fields on `item`, keeping any artwork already set.
  static func applyText(_ track: TrackItem, to item: AVPlayerItem) {
    let artwork = item.externalMetadata.filter { $0.identifier == .commonIdentifierArtwork }
    item.externalMetadata = textItems(for: track) + artwork
  }

  /// Replace the artwork on `item`, keeping the text fields.
  static func applyArtwork(_ data: Data, to item: AVPlayerItem) {
    let text = item.externalMetadata.filter { $0.identifier != .commonIdentifierArtwork }
    item.externalMetadata = text + [metadataItem(.commonIdentifierArtwork, data as NSData, dataType: kCMMetadataBaseDataType_JPEG as String)]
  }

  /// JPEG bytes for `image`, scaled down to `maxArtworkEdge` when larger.
  static func artworkData(_ image: UIImage) -> Data? {
    let pixelSize = CGSize(width: image.size.width * image.scale, height: image.size.height * image.scale)
    let longest = max(pixelSize.width, pixelSize.height)
    guard longest > 0 else { return nil }
    guard longest > maxArtworkEdge else { return image.jpegData(compressionQuality: 0.85) }
    let factor = maxArtworkEdge / longest
    let target = CGSize(width: (pixelSize.width * factor).rounded(), height: (pixelSize.height * factor).rounded())
    let format = UIGraphicsImageRendererFormat()
    format.scale = 1
    let scaled = UIGraphicsImageRenderer(size: target, format: format).image { _ in
      image.draw(in: CGRect(origin: .zero, size: target))
    }
    return scaled.jpegData(compressionQuality: 0.85)
  }

  private static func textItems(for track: TrackItem) -> [AVMetadataItem] {
    var items: [AVMetadataItem] = []
    if let title = track.title, !title.isEmpty {
      items.append(metadataItem(.commonIdentifierTitle, title as NSString))
    }
    if let artist = track.artist, !artist.isEmpty {
      items.append(metadataItem(.commonIdentifierArtist, artist as NSString))
    }
    if let album = track.album, !album.isEmpty {
      items.append(metadataItem(.commonIdentifierAlbumName, album as NSString))
    }
    return items
  }

  private static func metadataItem(
    _ identifier: AVMetadataIdentifier, _ value: NSCopying & NSObjectProtocol, dataType: String? = nil
  ) -> AVMetadataItem {
    let item = AVMutableMetadataItem()
    item.identifier = identifier
    item.value = value
    item.extendedLanguageTag = "und"
    if let dataType { item.dataType = dataType }
    return item.copy() as! AVMetadataItem
  }
}

extension TrackPlayer {
  /// `AVQueueBuilder.buildPlayerItems`, plus the artwork an AirPlay receiver
  /// shows. The builder stamps text only. Waiting for a track change to add
  /// the artwork misses every item built later for a track that is already
  /// current: the first play after AirPlay connects, queue rebuilds, recovery,
  /// engine swaps. Those reach the receiver with no artwork. So each item
  /// gets its own artwork as soon as it is built, from the shared loader's
  /// cache when it can.
  internal func buildPlayerItems(
    tracks: [TrackItem],
    queueItemIds: [String],
    config: PlayerConfig,
    server: ReadThroughServer? = nil
  ) -> [AVPlayerItem] {
    let items = AVQueueBuilder.buildPlayerItems(
      tracks: tracks, queueItemIds: queueItemIds, config: config, server: server)
    var trackById: [String: TrackItem] = [:]
    for (id, track) in zip(queueItemIds, tracks) where trackById[id] == nil {
      trackById[id] = track
    }
    for item in items {
      guard let id = item.queueItemId, let track = trackById[id],
            ExternalPlaybackMetadata.usesExternalPlayback(track, config: config) else { continue }
      stampExternalPlaybackArtwork(url: track.artworkUrl, on: item)
    }
    return items
  }

  /// Load `url` (the placeholder when it fails, as on the lock screen) and
  /// put it on `item`. The item is held weakly: one dropped before the load
  /// lands is left alone.
  private func stampExternalPlaybackArtwork(url: String?, on item: AVPlayerItem) {
    artworkResolver.loader.load(uri: url) { [weak self, weak item] image in
      guard let self, let item else { return }
      self.playerQueue.async {
        guard let data = ExternalPlaybackMetadata.artworkData(image ?? PlaceholderArtwork.image)
        else { return }
        ExternalPlaybackMetadata.applyArtwork(data, to: item)
      }
    }
  }

  /// Put the resolved artwork on every queued item for `queueItemId`, so an
  /// AirPlay receiver playing that item shows it. No-op unless external
  /// playback is enabled. Callable from any thread.
  internal func applyExternalPlaybackArtwork(_ image: UIImage, for queueItemId: String?) {
    guard let queueItemId else { return }
    playerQueue.async { [weak self] in
      guard let self, let engine = self.engine,
            ExternalPlaybackMetadata.usesExternalPlayback(self.track(forQueueItemId: queueItemId), config: self.config)
      else { return }
      let items = engine.allMediaItems.filter { $0.queueItemId == queueItemId }
      guard !items.isEmpty, let data = ExternalPlaybackMetadata.artworkData(image) else { return }
      items.forEach { ExternalPlaybackMetadata.applyArtwork(data, to: $0) }
    }
  }

  /// Re-stamp the text fields on the items for `queueItemId` after a
  /// metadata edit. Must run on `playerQueue`.
  internal func refreshExternalPlaybackText(_ track: TrackItem, for queueItemId: String) {
    guard ExternalPlaybackMetadata.usesExternalPlayback(track, config: config), let engine else { return }
    engine.allMediaItems
      .filter { $0.queueItemId == queueItemId }
      .forEach { ExternalPlaybackMetadata.applyText(track, to: $0) }
  }

  private func track(forQueueItemId id: String) -> TrackItem? {
    queueItemIds.firstIndex(of: id).flatMap { tracks[safe: $0] }
  }

  /// Point the engine's players at external playback for the current track:
  /// on for video, `PlayerConfig.allowsExternalPlayback` otherwise. Only takes
  /// effect while an AirPlay route is active. Must run on `playerQueue`.
  internal func refreshExternalPlaybackPolicy() {
    guard let engine else { return }
    let allowed = ExternalPlaybackMetadata.usesExternalPlayback(
      tracks[safe: currentTrackIndex], config: config)
    let players: [AVPlayer]
    if let crossfade = engine as? CrossfadeEngine {
      players = [crossfade.leadingPlayer, crossfade.standbyPlayer]
    } else if let gapless = engine as? GaplessEngine {
      players = [gapless.player]
    } else {
      players = []
    }
    // Only write on change: each write can renegotiate the AirPlay route.
    for player in players where player.allowsExternalPlayback != allowed {
      #if DEBUG
      NSLog(
        "[RNQP-AIRPLAY] allowsExternalPlayback -> \(allowed) idx=\(currentTrackIndex) "
          + "waits=\(player.automaticallyWaitsToMinimizeStalling) active=\(player.isExternalPlaybackActive)")
      #endif
      player.allowsExternalPlayback = allowed
    }
  }
}
