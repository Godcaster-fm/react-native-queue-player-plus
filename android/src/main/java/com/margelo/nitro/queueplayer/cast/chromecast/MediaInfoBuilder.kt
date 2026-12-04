package com.margelo.nitro.queueplayer.cast.chromecast

import android.net.Uri
import androidx.annotation.VisibleForTesting
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.common.images.WebImage
import com.margelo.nitro.queueplayer.cast.CastMediaItem
import com.margelo.nitro.queueplayer.cast.http.MediaServerHandle
import java.io.File

/**
 * Translate a [CastMediaItem] into a Cast SDK [MediaInfo] ready for
 * `RemoteMediaClient.load(MediaLoadRequestData.Builder().setMediaInfo(...))`.
 *
 * URL decision table:
 * - `http://` / `https://` → pass through unchanged. Host app's
 *   network config is responsible for cleartext permission if relevant.
 * - `file://` URI or on-disk path → register the file with
 *   [MediaServerHandle] and use the returned LAN HTTP URL so the
 *   receiver can fetch it.
 * - Anything else → `IllegalArgumentException`. Data URIs, resource
 *   URIs, and bundle-packed assets are not streamable to a remote
 *   receiver and should be rejected loudly.
 */
internal object MediaInfoBuilder {

  fun build(
    item: CastMediaItem,
    handle: MediaServerHandle,
    lanAddress: String?,
  ): MediaInfo {
    val uri = item.uri
    val scheme = uri.scheme?.lowercase()
    // Guess from the source URI, not the served URL: a local file is served
    // at an extensionless `/media/<token>` path.
    val contentType = item.contentType ?: guessContentType(uri.toString(), item.isVideo)

    val url: String = when {
      scheme == "http" || scheme == "https" -> uri.toString()
      scheme == "file" || scheme == null -> {
        val path = uri.path
          ?: throw IllegalArgumentException("Local URI has no path: $uri")
        val file = File(path)
        if (!file.isFile) {
          throw IllegalArgumentException("Local file does not exist: $path")
        }
        val address = lanAddress
          ?: throw IllegalStateException(
            "No LAN address available yet — cannot serve local file to receiver"
          )
        handle.register(file, address, contentType)
      }
      else -> throw IllegalArgumentException(
        "Unsupported URI scheme '$scheme' for Chromecast: $uri"
      )
    }

    // The receiver picks its layout from the metadata type: MOVIE renders the
    // video full screen, MUSIC_TRACK renders the artwork with track details.
    // Each queue item carries its own type, so the receiver switches between
    // the two as the queue advances.
    val metadata = if (item.isVideo) {
      MediaMetadata(MediaMetadata.MEDIA_TYPE_MOVIE).apply {
        item.title?.let { putString(MediaMetadata.KEY_TITLE, it) }
        item.artist?.let { putString(MediaMetadata.KEY_SUBTITLE, it) }
      }
    } else {
      MediaMetadata(MediaMetadata.MEDIA_TYPE_MUSIC_TRACK).apply {
        item.title?.let { putString(MediaMetadata.KEY_TITLE, it) }
        item.artist?.let {
          putString(MediaMetadata.KEY_ARTIST, it)
          putString(MediaMetadata.KEY_ALBUM_ARTIST, it)
        }
        item.album?.let { putString(MediaMetadata.KEY_ALBUM_TITLE, it) }
      }
    }
    artworkUrl(item.artwork, handle, lanAddress)?.let {
      metadata.addImage(WebImage(Uri.parse(it)))
    }

    return MediaInfo.Builder(url)
      .setStreamType(MediaInfo.STREAM_TYPE_BUFFERED)
      .setContentType(contentType)
      .setMetadata(metadata)
      .apply { item.durationMs?.takeIf { it > 0L }?.let { setStreamDuration(it) } }
      .build()
  }

  /**
   * Artwork URL the receiver can fetch: remote URLs pass through, local files
   * are served over the LAN like media. Artwork is decorative, so anything
   * unservable is dropped instead of failing the load.
   */
  private fun artworkUrl(artwork: Uri?, handle: MediaServerHandle, lanAddress: String?): String? {
    artwork ?: return null
    return when (artwork.scheme?.lowercase()) {
      "http", "https" -> artwork.toString()
      "file", null -> {
        val file = artwork.path?.let(::File)?.takeIf { it.isFile } ?: return null
        val address = lanAddress ?: return null
        runCatching { handle.register(file, address, guessImageType(file.name)) }.getOrNull()
      }
      else -> null
    }
  }

  private fun extensionOf(url: String): String {
    val path = url.substringBefore('?').substringBefore('#')
    return path.substringAfterLast('/').substringAfterLast('.', "").lowercase()
  }

  private fun guessImageType(name: String): String? = when (extensionOf(name)) {
    "jpg", "jpeg" -> "image/jpeg"
    "png" -> "image/png"
    "webp" -> "image/webp"
    "gif" -> "image/gif"
    else -> null
  }

  @VisibleForTesting
  internal fun guessContentType(url: String, isVideo: Boolean): String {
    val ext = extensionOf(url)
    when (ext) {
      "m3u8" -> return "application/x-mpegurl"
      "mpd" -> return "application/dash+xml"
    }
    if (isVideo) {
      return when (ext) {
        "webm" -> "video/webm"
        "mov" -> "video/quicktime"
        "mkv" -> "video/x-matroska"
        "ts" -> "video/mp2t"
        // mp4 is the only video container every receiver decodes; use it for
        // unknown extensions too rather than an octet-stream it would reject.
        else -> "video/mp4"
      }
    }
    return when (ext) {
      "mp3" -> "audio/mpeg"
      "m4a", "mp4" -> "audio/mp4"
      "aac" -> "audio/aac"
      "flac" -> "audio/flac"
      "ogg", "oga", "opus" -> "audio/ogg"
      "wav", "wave" -> "audio/x-wav"
      else -> "application/octet-stream"
    }
  }
}
