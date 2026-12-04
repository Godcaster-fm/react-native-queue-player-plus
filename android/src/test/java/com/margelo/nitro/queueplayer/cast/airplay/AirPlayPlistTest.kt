package com.margelo.nitro.queueplayer.cast.airplay

import org.junit.Assert.*
import org.junit.Test

class AirPlayPlistTest {
  @Test fun `receiver event decodes nested binary plist and CMTime`() {
    val bytes = javaClass.getResourceAsStream("/airplay/playback-info.plist")!!.readBytes()
    val envelope = AirPlayPlist.decode(bytes) as Map<*, *>
    val message = AirPlayPlist.decode((envelope["params"] as Map<*, *>)["data"] as ByteArray) as Map<*, *>
    val info = message["info"] as Map<*, *>
    assertEquals("playbackInfo", message["type"])
    assertEquals("playing", info["playbackState"])
    assertTrue((info["totalVideoFrames"] as Number).toLong() > 0)
    assertTrue(AirPlayVideoSession.milliseconds(info["position"])!! > 0)
  }

  @Test fun `round trip handles nested command and unicode URL`() {
    val item = mapOf("uuid" to "example", "Content-Location" to "https://example.com/日本語.mp4", "Start-Position" to mapOf("value" to 12000L, "timescale" to 1000L, "flags" to 1L))
    val value = mapOf("type" to "insertPlayQueueItem", "item" to item, "rate" to 1.0, "enabled" to true, "negative" to -1L, "list" to (0L..30L).toList())
    assertEquals(value, AirPlayPlist.decode(AirPlayPlist.encode(value)))
  }

  @Test fun `truncated and malicious plists are rejected`() {
    val bytes = AirPlayPlist.encode(mapOf("rate" to 1.0))
    for (size in bytes.indices) {
      assertThrows(Exception::class.java) { AirPlayPlist.decode(bytes.copyOf(size)) }
    }
    val badOffset = bytes.clone()
    java.util.Arrays.fill(badOffset, badOffset.size - 8, badOffset.size, 0xff.toByte())
    assertThrows(IllegalArgumentException::class.java) { AirPlayPlist.decode(badOffset) }
  }

  @Test fun `video capability requires both high feature bits`() {
    assertTrue(AirPlayTxtParser.parse(mapOf("features" to "0x007f8ad0,0x038bcf46")).supportsUnifiedVideo)
    assertFalse(AirPlayTxtParser.parse(mapOf("features" to "0x007f8ad0,0x0389cf46")).supportsUnifiedVideo)
    assertFalse(AirPlayTxtParser.parse(mapOf("features" to "0x007f8ad0,0x038bcf06")).supportsUnifiedVideo)
    assertFalse(AirPlayTxtParser.parse(emptyMap()).supportsUnifiedVideo)
  }

  @Test fun `invalid CMTime cannot corrupt playback position`() {
    assertNull(AirPlayVideoSession.milliseconds(mapOf("value" to 100, "timescale" to 0)))
    assertNull(AirPlayVideoSession.milliseconds(mapOf("value" to 100, "timescale" to 1, "flags" to 0)))
    assertEquals(500L, AirPlayVideoSession.milliseconds(mapOf("value" to 300, "timescale" to 600, "flags" to 1)))
  }
}
