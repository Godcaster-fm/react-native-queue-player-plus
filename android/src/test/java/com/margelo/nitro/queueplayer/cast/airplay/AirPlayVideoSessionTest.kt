package com.margelo.nitro.queueplayer.cast.airplay

import android.net.Uri
import com.margelo.nitro.queueplayer.cast.*
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AirPlayVideoSessionTest {
  private class Transport : AirPlayVideoTransport {
    val commands = ConcurrentLinkedQueue<Map<*, *>>()
    val events = ConcurrentLinkedQueue<ByteArray>()
    val destroyed = CountDownLatch(1)
    override fun request(operation: Int, streamId: Long, body: ByteArray?): ByteArray {
      check(destroyed.count != 0L) { "Native call after destroy" }
      if (operation == 0) return AirPlayPlist.encode(mapOf("streams" to listOf(mapOf("streamID" to 13))))
      if (operation == 1) {
        val envelope = AirPlayPlist.decode(body!!) as Map<*, *>
        commands.add(AirPlayPlist.decode((envelope["params"] as Map<*, *>)["data"] as ByteArray) as Map<*, *>)
      }
      return ByteArray(0)
    }
    override fun event(): ByteArray? = events.poll()
    override fun disconnect() = Unit
    override fun destroy() { destroyed.countDown() }
    fun insert() = commands.last { it["type"] == "insertPlayQueueItem" }["item"] as Map<*, *>
    fun report(info: Map<String, Any>) {
      events.add(AirPlayPlist.encode(mapOf("params" to mapOf("data" to AirPlayPlist.encode(info)))))
    }
  }
  private fun item(name: String) = CastMediaItem(Uri.parse("https://example.com/$name"))
  private fun awaitCondition(check: () -> Boolean) {
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
    while (!check() && System.nanoTime() < deadline) Thread.sleep(10)
    assertTrue(check())
  }

  @Test fun `paused handoff uses receiver URL and retains offset`() = runBlocking {
    val transport = Transport()
    val session = AirPlayVideoSession(RuntimeEnvironment.getApplication(), transport)
    try {
      session.load(listOf(item("movie.mp4")), 0, 12_000, false)
      val insert = transport.insert()
      assertEquals("https://example.com/movie.mp4", insert["Content-Location"])
      assertEquals(12000L, (insert["Start-Position"] as Map<*, *>)["value"])
      assertEquals(0.0, transport.commands.last { it["type"] == "setRate" }["rate"])
      assertFalse(session.isPushSink)
      session.play()
      awaitCondition { transport.commands.last { it["type"] == "setRate" }["rate"] == 1.0 }
    } finally { session.close() }
    assertTrue(transport.destroyed.await(3, TimeUnit.SECONDS))
  }

  @Test fun `queue edits preserve active item and ignore previous item events`() = runBlocking {
    val transport = Transport()
    val session = AirPlayVideoSession(RuntimeEnvironment.getApplication(), transport)
    try {
      session.load(listOf(item("a.mp4"), item("b.m3u8")), 1, 0, true)
      val oldId = transport.insert()["uuid"] as String
      assertEquals("https://example.com/b.m3u8", transport.insert()["HLS-Content-Location"])
      session.queueInsert(listOf(item("c.mp4")), 0)
      assertEquals(2, session.currentTrackIndex.value)
      session.queueMove(2, 0)
      assertEquals(0, session.currentTrackIndex.value)
      session.queueRemove(listOf(0))
      assertEquals("https://example.com/c.mp4", transport.insert()["Content-Location"])
      transport.report(mapOf("type" to "playbackState", "name" to "playing", "item" to mapOf("uuid" to oldId), "params" to mapOf("position" to 90)))
      Thread.sleep(200)
      assertEquals(0L, session.positionMs.value)
      val id = transport.insert()["uuid"] as String
      transport.report(mapOf("type" to "playbackInfo", "info" to mapOf("item" to mapOf("uuid" to id), "playbackState" to "playing", "position" to 2, "duration" to 30)))
      awaitCondition { session.positionMs.value == 2000L }
      assertEquals(RemotePlaybackState.PLAYING, session.state.value)
      session.queueClear()
      assertEquals(-1, session.currentTrackIndex.value)
      assertEquals(RemotePlaybackState.IDLE, session.state.value)
    } finally { session.close(); session.close() }
    assertTrue(transport.destroyed.await(3, TimeUnit.SECONDS))
  }

  @Test fun `receiver completion advances queue and final item ends`() = runBlocking {
    val transport = Transport()
    val session = AirPlayVideoSession(RuntimeEnvironment.getApplication(), transport)
    try {
      session.load(listOf(item("a.mp4"), item("b.mp4")), 0, 0, true)
      fun finish() = transport.report(mapOf("type" to "notification", "name" to "didPlayToEndTime", "item" to mapOf("uuid" to transport.insert()["uuid"]!!)))
      finish()
      awaitCondition { session.currentTrackIndex.value == 1 }
      finish()
      awaitCondition { session.state.value == RemotePlaybackState.ENDED }
    } finally { session.close() }
    assertTrue(transport.destroyed.await(3, TimeUnit.SECONDS))
  }
}
