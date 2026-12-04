package com.margelo.nitro.queueplayer.cast.airplay

import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.margelo.nitro.queueplayer.cast.CastMediaItem
import com.margelo.nitro.queueplayer.cast.RemotePlaybackState
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AirPlayVideoSessionTest {

  private class FakeLink(val failSetup: Boolean = false) : AirPlayVideoLink {
    val commands = CopyOnWriteArrayList<Map<*, *>>()
    val setups = CopyOnWriteArrayList<String?>()
    val events = LinkedBlockingQueue<ByteArray>()
    @Volatile var shut = false
    @Volatile var released = false

    override fun request(
      method: String, path: String?, body: ByteArray?, headers: Map<String, String>,
    ): AirPlayVideoLink.Response {
      if (shut) throw IOException("closed")
      if (method == "SETUP") {
        setups.add(path)
        if (failSetup) return AirPlayVideoLink.Response(500, ByteArray(0))
        return AirPlayVideoLink.Response(
          200, AirPlayPlist.encode(mapOf("streams" to listOf(mapOf("streamID" to 42L)))),
        )
      }
      if (path == "/command") {
        check(headers["X-Apple-StreamID"] == "42")
        val outer = AirPlayPlist.decode(body!!) as Map<*, *>
        commands.add(AirPlayPlist.decode((outer["params"] as Map<*, *>)["data"] as ByteArray) as Map<*, *>)
      }
      return AirPlayVideoLink.Response(200, ByteArray(0))
    }

    override fun nextEvent(timeoutMs: Int): ByteArray? {
      if (shut) throw IOException("closed")
      return events.poll(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
    }

    override fun shutdown() { shut = true }
    override fun release() { released = true }

    fun types() = commands.map { it["type"] }.filter { it != "playbackInfo" }

    fun send(message: Map<String, Any>) {
      events.add(AirPlayVideoProtocol.command(message))
    }
  }

  private val worker = Executors.newSingleThreadScheduledExecutor()
  private val links = CopyOnWriteArrayList<FakeLink>()
  private var failNextSetup = false
  private var releasedAudio = 0
  private val audioHandoffs = CopyOnWriteArrayList<Pair<Int, Boolean>>()

  private val session = AirPlayVideoSession(
    context = ApplicationProvider.getApplicationContext(),
    links = { FakeLink(failNextSetup).also { links.add(it) } },
    receiverDeviceId = "AA:BB:CC:DD:EE:FF",
    releaseAudio = { releasedAudio++ },
    onAudioItem = { index, play -> audioHandoffs.add(index to play) },
    worker = worker,
    mainHandler = null,
  )

  private fun video(name: String) = CastMediaItem(Uri.parse("https://cdn.test/$name.m3u8"), title = name, isVideo = true)
  private fun audio(name: String) = CastMediaItem(Uri.parse("https://cdn.test/$name.mp3"), title = name)

  private fun flush() = worker.submit {}.get(5, TimeUnit.SECONDS)

  private fun eventually(what: String, check: () -> Boolean) {
    val deadline = System.currentTimeMillis() + 5_000
    while (System.currentTimeMillis() < deadline) {
      flush()
      if (check()) return
      Thread.sleep(10)
    }
    throw AssertionError("timed out waiting for $what")
  }

  @After
  fun tearDown() {
    session.close()
    worker.awaitTermination(5, TimeUnit.SECONDS)
  }

  @Test
  fun `a video item plays on the receiver after the audio stream is released`() = runBlocking {
    session.load(listOf(video("a"), audio("b")), 0, 0, true)
    val link = links.single()
    assertEquals(1, releasedAudio)
    assertEquals(listOf<String?>(null), link.setups)
    assertEquals(listOf("insertPlayQueueItem", "setProperty", "setRate"), link.types())
    val item = link.commands[0]["item"] as Map<*, *>
    assertEquals("https://cdn.test/a.m3u8", item["Content-Location"])
    assertEquals("streaming", item["mediaType"])
    assertEquals(1.0, link.commands[2]["rate"])
    assertEquals(RemotePlaybackState.LOADING, session.state.value)

    link.send(
      mapOf(
        "type" to "playbackState", "name" to "playing",
        "params" to mapOf("position" to mapOf("value" to 5000L, "timescale" to 1000L, "flags" to 1L, "epoch" to 0L)),
      )
    )
    eventually("playing") { session.state.value == RemotePlaybackState.PLAYING }
    assertEquals(5_000L, session.positionMs.value)
    assertTrue(session.hasReportedState)

    session.pause()
    flush()
    assertEquals(0.0, link.commands.last { it["type"] == "setRate" }["rate"])
  }

  @Test
  fun `the next video gets a fresh link and an audio track hands back to AirPlay audio`() = runBlocking {
    session.load(listOf(video("a"), video("b"), audio("c")), 0, 0, true)
    val first = links.single()
    first.send(mapOf("type" to "notification", "name" to "itemPlayedToEnd"))
    eventually("second link") { links.size == 2 }
    assertTrue(first.released)
    assertEquals(1, session.currentTrackIndex.value)
    assertEquals("https://cdn.test/b.m3u8", (links[1].commands[0]["item"] as Map<*, *>)["Content-Location"])
    assertEquals(1, releasedAudio)

    links[1].send(mapOf("type" to "playbackState", "name" to "stopped", "reason" to "ended"))
    eventually("audio handoff") { audioHandoffs.isNotEmpty() }
    assertEquals(listOf(2 to true), audioHandoffs.toList())
    assertTrue(links[1].released)
    assertFalse(session.resumesLocalOnClose)
  }

  @Test
  fun `an audio start item never opens a link`() = runBlocking {
    session.load(listOf(audio("a"), video("b")), 0, 0, false)
    assertTrue(links.isEmpty())
    assertEquals(0, releasedAudio)
    assertEquals(listOf(0 to false), audioHandoffs.toList())
  }

  @Test
  fun `a video the receiver rejects streams as audio instead`() = runBlocking {
    failNextSetup = true
    session.load(listOf(video("a")), 0, 0, true)
    assertEquals(listOf(0 to true), audioHandoffs.toList())
    assertTrue(links.single().released)
  }

  @Test
  fun `a stop from the TV pauses and play restarts the item where it was`() = runBlocking {
    session.load(listOf(video("a")), 0, 0, true)
    val link = links.single()
    link.send(
      mapOf(
        "type" to "playbackState", "name" to "playing",
        "params" to mapOf("position" to 30.0),
      )
    )
    link.send(mapOf("type" to "playbackState", "name" to "stopped"))
    eventually("paused") { session.state.value == RemotePlaybackState.PAUSED }
    session.play()
    eventually("restart") { links.size == 2 }
    val restart = links[1].commands.first { it["type"] == "seek" }
    assertEquals(30_000L, ((restart["time"] as Map<*, *>)["value"] as Number).toLong())
  }

  @Test
  fun `losing the event channel reports the session dead`() = runBlocking {
    var died: String? = null
    session.deathListener = { died = it }
    session.load(listOf(video("a")), 0, 0, true)
    links.single().shut = true
    eventually("death") { died != null }
    assertEquals(RemotePlaybackState.ERROR, session.state.value)
  }
}
