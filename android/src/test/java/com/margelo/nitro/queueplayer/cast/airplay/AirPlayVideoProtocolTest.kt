package com.margelo.nitro.queueplayer.cast.airplay

import com.margelo.nitro.queueplayer.cast.airplay.AirPlayVideoProtocol.Event
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AirPlayVideoProtocolTest {

  private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

  // Receiver event bodies, encoded by Python's plistlib in the shape the Roku sends.
  private val playing = hex(
    "62706c6973743030d1010256706172616d73d1030454646174614f10da62706c6973743030d3010203040516546e616d6556706172616d73547479706557706c6179696e67d3060708091215586475726174696f6e58706f736974696f6e5472617465d40a0b0c0d0e0f10115565706f636855666c6167735974696d657363616c655576616c756510001001123b9aca00130000034630b8a000d40a0b0c0d0e0f13141103e81130d4233ff00000000000005d706c61796261636b5374617465080f141b20282f3841464f555b656b6d6f747d86898c9500000000000001010000000000000017000000000000000000000000000000a3080b12151a00000000000001010000000000000005000000000000000000000000000000f7"
  )
  private val ended = hex(
    "62706c6973743030d1010256706172616d73d1030454646174614f105b62706c6973743030d201020304546e616d6554747970655f100f6974656d506c61796564546f456e645c6e6f74696669636174696f6e080d1217290000000000000101000000000000000500000000000000000000000000000036080b12151a0000000000000101000000000000000500000000000000000000000000000078"
  )
  private val stoppedEnded = hex(
    "62706c6973743030d1010256706172616d73d1030454646174614f106362706c6973743030d3010203040506546e616d6556726561736f6e54747970655773746f7070656455656e6465645d706c61796261636b5374617465080f141b20282e000000000000010100000000000000070000000000000000000000000000003c080b12151a0000000000000101000000000000000500000000000000000000000000000080"
  )
  private val setupReply = hex(
    "62706c6973743030d101025773747265616d73a103d2040506075873747265616d49445474797065130000001cbe991a141082080b13151a2328310000000000000101000000000000000800000000000000000000000000000033"
  )

  @Test
  fun `parses playbackState with CMTime position and duration`() {
    assertEquals(Event.State("playing", null, 12_500, 3_600_000), AirPlayVideoProtocol.parseEvent(playing))
  }

  @Test
  fun `parses end of item`() {
    assertEquals(Event.ItemEnded, AirPlayVideoProtocol.parseEvent(ended))
    assertEquals(Event.State("stopped", "ended", null, null), AirPlayVideoProtocol.parseEvent(stoppedEnded))
  }

  @Test
  fun `garbage is ignored`() {
    assertEquals(Event.Other, AirPlayVideoProtocol.parseEvent(byteArrayOf(1, 2, 3)))
    assertEquals(Event.Other, AirPlayVideoProtocol.parseEvent(ByteArray(0)))
  }

  @Test
  fun `reads the stream id from the SETUP reply`() {
    assertEquals(123456789012L, AirPlayVideoProtocol.parseStreamId(setupReply))
    assertNull(AirPlayVideoProtocol.parseStreamId(ended))
  }

  @Test
  fun `parses seek and playbackInfo replies and errors`() {
    assertEquals(
      Event.SeekDone(7, 30_000),
      AirPlayVideoProtocol.parseMessage(mapOf("type" to "seek", "kind" to "response", "messageID" to 7L, "position" to 30.0)),
    )
    assertEquals(
      Event.Info(1_000, 2_000, 1.0),
      AirPlayVideoProtocol.parseMessage(
        mapOf("info" to mapOf("position" to 1.0, "duration" to 2.0, "rate" to 1.0)),
      ),
    )
    assertTrue(
      AirPlayVideoProtocol.parseMessage(mapOf("type" to "playbackState", "error" to mapOf("code" to -12938L)))
        is Event.Failed,
    )
  }

  @Test
  fun `invalid CMTimes give no position`() {
    assertNull(AirPlayVideoProtocol.millis(mapOf("value" to 5L, "timescale" to 0L, "flags" to 1L)))
    assertNull(AirPlayVideoProtocol.millis(mapOf("value" to 5L, "timescale" to 1000L, "flags" to 0L)))
    assertNull(AirPlayVideoProtocol.millis(-1.0))
    assertNull(AirPlayVideoProtocol.millis(Double.NaN))
  }

  @Test
  fun `HLS items queue as streaming, files with a start position`() {
    val hls = AirPlayVideoProtocol.insertItem("U", "https://h/x.m3u8", hls = true, startMs = 0, bundleId = "b")
    val hlsItem = hls["item"] as Map<*, *>
    assertEquals("streaming", hlsItem["mediaType"])
    assertEquals("https://h/x.m3u8", hlsItem["Content-Location"])
    assertFalse(hlsItem.containsKey("Start-Position"))

    val file = AirPlayVideoProtocol.insertItem("U", "https://h/x.mp4", hls = false, startMs = 4_000, bundleId = "b")
    val fileItem = file["item"] as Map<*, *>
    assertEquals("file", fileItem["mediaType"])
    assertEquals(4_000L, ((fileItem["Start-Position"] as Map<*, *>)["value"] as Number).toLong())
  }

  @Test
  fun `commands nest the message plist under params data`() {
    val body = AirPlayVideoProtocol.command(AirPlayVideoProtocol.setRate(0.0))
    val outer = AirPlayPlist.decode(body) as Map<*, *>
    val data = (outer["params"] as Map<*, *>)["data"] as ByteArray
    assertEquals(mapOf("type" to "setRate", "rate" to 0.0), AirPlayPlist.decode(data))
  }

  @Test
  fun `stream setup names the receiver's control channel`() {
    val setup = AirPlayPlist.decode(AirPlayVideoProtocol.streamSetup("C", "aa:bb:cc:dd:ee:ff")) as Map<*, *>
    val stream = (setup["streams"] as List<*>)[0] as Map<*, *>
    assertEquals(130L, stream["type"])
    assertEquals("AA:BB:CC:DD:EE:FF-RCS-2", stream["channelID"])
  }
}
