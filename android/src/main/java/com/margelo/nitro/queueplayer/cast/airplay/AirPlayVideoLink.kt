package com.margelo.nitro.queueplayer.cast.airplay

import java.io.IOException

/**
 * One paired AirPlay control link carrying a single video item: control
 * requests on the encrypted RTSP channel and receiver events on the event
 * channel. [nextEvent] may block on one thread while [request] runs on
 * another; [shutdown] and [release] must not race either.
 */
internal interface AirPlayVideoLink {
  class Response(val status: Int, val body: ByteArray)

  /** [path] null targets the session URL (stream SETUP). */
  @Throws(IOException::class)
  fun request(
    method: String,
    path: String?,
    body: ByteArray? = null,
    headers: Map<String, String> = emptyMap(),
  ): Response

  /** Next event body; null when [timeoutMs] passes; throws once the channel closes. */
  @Throws(IOException::class)
  fun nextEvent(timeoutMs: Int): ByteArray?

  /** TEARDOWN and close sockets; unblocks [nextEvent]. Idempotent. */
  fun shutdown()

  /** Free native state. Call after [shutdown] once no thread is inside the link. */
  fun release()

  fun interface Factory {
    /** Open a paired link ready for the stream SETUP. Blocking; throws on failure. */
    fun open(): AirPlayVideoLink
  }
}

internal class NativeAirPlayVideoLink(private val handle: Long) : AirPlayVideoLink {
  @Volatile private var shut = false
  @Volatile private var released = false

  override fun request(
    method: String,
    path: String?,
    body: ByteArray?,
    headers: Map<String, String>,
  ): AirPlayVideoLink.Response {
    if (shut) throw IOException("AirPlay video link closed")
    // Header values are ours (stream ids, fixed strings); reject CR/LF anyway.
    val extra = buildString {
      append(HEADERS)
      for ((k, v) in headers) {
        require(k.none { it == '\r' || it == '\n' } && v.none { it == '\r' || it == '\n' })
        append(k).append(": ").append(v).append("\r\n")
      }
    }
    val raw = AirPlay2JNI.nativeAp2Request(
      handle, method, path,
      if (body != null) AirPlayVideoProtocol.CONTENT_TYPE else null,
      body, extra,
    ) ?: throw IOException("AirPlay $method ${path ?: "session"} failed")
    if (raw.size < 4) throw IOException("AirPlay $method: short reply")
    val status = ((raw[0].toInt() and 0xff) shl 24) or ((raw[1].toInt() and 0xff) shl 16) or
      ((raw[2].toInt() and 0xff) shl 8) or (raw[3].toInt() and 0xff)
    return AirPlayVideoLink.Response(status, raw.copyOfRange(4, raw.size))
  }

  override fun nextEvent(timeoutMs: Int): ByteArray? {
    if (shut) throw IOException("AirPlay video link closed")
    return AirPlay2JNI.nativeAp2VideoEvent(handle, timeoutMs)
  }

  @Synchronized
  override fun shutdown() {
    if (shut) return
    shut = true
    AirPlay2JNI.nativeAp2Disconnect(handle)
  }

  @Synchronized
  override fun release() {
    if (released) return
    released = true
    if (!shut) shutdown()
    AirPlay2JNI.nativeAp2Destroy(handle)
  }

  private companion object {
    const val HEADERS = "User-Agent: AirPlay/550.10\r\n"
  }
}
