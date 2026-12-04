package com.margelo.nitro.queueplayer.cast.airplay

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [AirPlayTxtParser] classifies AirPlay `am=`/`model=` identifiers into the
 * `deviceClass` the discovery filter keys on. Mac models must land in
 * `"computer"` (so `hideAirPlayComputers` can drop them) while Apple TV and
 * HomePod must not.
 */
class AirPlayTxtParserClassificationTest {

  private fun classOf(model: String): String =
    AirPlayTxtParser.parse(mapOf("am" to model)).deviceClass

  @Test
  fun `Mac models classify as computer`() {
    for (model in listOf("Mac17,4", "MacBookPro18,3", "MacBookAir10,1", "Macmini9,1", "MacPro7,1", "iMac21,1")) {
      assertEquals("$model should be a computer", "computer", classOf(model))
    }
  }

  @Test
  fun `Apple TV and HomePod do not classify as computer`() {
    assertEquals("tv", classOf("AppleTV11,1"))
    assertEquals("speaker", classOf("AudioAccessory5,1"))
  }

  @Test
  fun `the model key is a fallback when am is absent`() {
    assertEquals("computer", AirPlayTxtParser.parse(mapOf("model" to "Mac17,4")).deviceClass)
  }

  // Feature strings captured from real receivers on the test network.
  @Test
  fun `video support comes from feature bit 49`() {
    fun video(features: String) = AirPlayTxtParser.parse(mapOf("features" to features)).supportsVideo
    // Roku (AirPlay SDK TV): no AirPlay 2 bit 27, but plays video.
    assertEquals(true, video("0x7F8AD0,0x38BCF46"))
    assertEquals(true, video("0x4A7FDFD5,0xBC177FDE")) // Apple TV 4K
    assertEquals(true, video("0x4A7FCFD5,0x38174FDE")) // Mac mini
    assertEquals(false, video("0x4A7FCA00,0xBC354BD0")) // HomePod
    assertEquals(false, video("0x5A7FFFF7")) // low word only
  }
}
