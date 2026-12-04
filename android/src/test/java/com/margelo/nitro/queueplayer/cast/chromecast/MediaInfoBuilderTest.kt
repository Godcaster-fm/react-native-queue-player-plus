package com.margelo.nitro.queueplayer.cast.chromecast

import android.net.Uri
import com.google.android.gms.cast.MediaMetadata
import com.margelo.nitro.queueplayer.cast.CastMediaItem
import com.margelo.nitro.queueplayer.cast.http.LocalMediaServer
import com.margelo.nitro.queueplayer.cast.http.MediaServerHandle
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The Default Media Receiver picks its layout from each item's metadata
 * type: MOVIE plays the video on the TV, MUSIC_TRACK shows the artwork.
 * Mixed queues rely on every item carrying the right type and content type.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MediaInfoBuilderTest {

  // Registering a file needs no running server; the port is unused here.
  private val handle = MediaServerHandle(LocalMediaServer(), "test-session")

  private fun build(item: CastMediaItem, lanAddress: String? = "192.168.1.5") =
    MediaInfoBuilder.build(item, handle, lanAddress)

  @Test
  fun `video item is a movie with a video content type and keeps its poster`() {
    val info = build(
      CastMediaItem(
        uri = Uri.parse("https://h/clip.mp4"),
        title = "Clip",
        artist = "Studio",
        artwork = Uri.parse("https://h/poster.jpg"),
        isVideo = true,
      )
    )
    assertEquals(MediaMetadata.MEDIA_TYPE_MOVIE, info.metadata!!.mediaType)
    assertEquals("video/mp4", info.contentType)
    assertEquals("Clip", info.metadata!!.getString(MediaMetadata.KEY_TITLE))
    assertEquals("Studio", info.metadata!!.getString(MediaMetadata.KEY_SUBTITLE))
    assertEquals("https://h/poster.jpg", info.metadata!!.images.single().url.toString())
  }

  @Test
  fun `audio item is a music track with artwork`() {
    val info = build(
      CastMediaItem(
        uri = Uri.parse("https://h/song.mp4"),
        title = "Song",
        artist = "Artist",
        album = "Album",
        artwork = Uri.parse("https://h/art.jpg"),
      )
    )
    assertEquals(MediaMetadata.MEDIA_TYPE_MUSIC_TRACK, info.metadata!!.mediaType)
    assertEquals("audio/mp4", info.contentType)
    assertEquals("Artist", info.metadata!!.getString(MediaMetadata.KEY_ARTIST))
    assertEquals("https://h/art.jpg", info.metadata!!.images.single().url.toString())
  }

  @Test
  fun `local artwork is served over the LAN`() {
    val art = File.createTempFile("art", ".png").apply { writeBytes(byteArrayOf(1)) }
    try {
      val info = build(
        CastMediaItem(uri = Uri.parse("https://h/song.mp3"), artwork = Uri.fromFile(art))
      )
      val url = info.metadata!!.images.single().url.toString()
      assertTrue(url, url.startsWith("http://192.168.1.5:"))
      assertTrue(url, url.contains("/media/"))
    } finally {
      art.delete()
    }
  }

  @Test
  fun `unservable artwork is dropped without failing the load`() {
    val missing = build(
      CastMediaItem(uri = Uri.parse("https://h/song.mp3"), artwork = Uri.parse("file:///nope.jpg"))
    )
    assertTrue(missing.metadata!!.images.isEmpty())
    val noAddress = build(
      CastMediaItem(uri = Uri.parse("https://h/song.mp3"), artwork = Uri.parse("content://x/art")),
      lanAddress = null,
    )
    assertTrue(noAddress.metadata!!.images.isEmpty())
  }

  @Test
  fun `content type guesses`() {
    assertEquals("application/x-mpegurl", MediaInfoBuilder.guessContentType("https://h/a.m3u8?t=1", false))
    assertEquals("application/x-mpegurl", MediaInfoBuilder.guessContentType("https://h/v.m3u8", true))
    assertEquals("video/webm", MediaInfoBuilder.guessContentType("https://h/v.webm", true))
    assertEquals("video/mp4", MediaInfoBuilder.guessContentType("https://h/video", true))
    assertEquals("audio/mpeg", MediaInfoBuilder.guessContentType("https://h/a.mp3", false))
    assertEquals("application/octet-stream", MediaInfoBuilder.guessContentType("https://h.com/a", false))
  }
}
