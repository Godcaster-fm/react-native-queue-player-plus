package com.margelo.nitro.queueplayer.cast.airplay

/**
 * Message formats for AirPlay's video play queue (feature bit 49), as
 * accepted by receivers that have no legacy `POST /play` (verified against
 * a Roku running Apple's AirPlay SDK; Apple TVs and Macs speak it too).
 *
 * Flow on one paired link: SETUP session → RECORD → [streamSetup] (type 130)
 * → `POST /command` with [command] envelopes ([insertItem], [actionAtItemEnd],
 * [setRate], …). The receiver answers on the event channel; [parseEvent]
 * turns those bodies into [Event]s. One link plays one item: a second
 * `insertPlayQueueItem` on the same link replays the first item.
 */
internal object AirPlayVideoProtocol {

  const val CONTENT_TYPE = "application/x-apple-binary-plist"
  private const val CLIENT_TYPE_UUID = "A6B27562-B43A-4F2D-B75F-82391E250194"

  /** Body of the type-130 remote-control stream SETUP. */
  fun streamSetup(clientUuid: String, receiverDeviceId: String): ByteArray =
    AirPlayPlist.encode(
      mapOf(
        "streams" to listOf(
          mapOf(
            "type" to 130,
            "controlType" to 1,
            "channelID" to "${receiverDeviceId.uppercase()}-RCS-2",
            "clientUUID" to clientUuid,
            "clientTypeUUID" to CLIENT_TYPE_UUID,
          )
        )
      )
    )

  /** `streams[0].streamID` from the stream SETUP reply, or null. */
  fun parseStreamId(body: ByteArray): Long? {
    val root = runCatching { AirPlayPlist.decode(body) }.getOrNull() as? Map<*, *> ?: return null
    val stream = (root["streams"] as? List<*>)?.firstOrNull() as? Map<*, *> ?: return null
    return (stream["streamID"] as? Number)?.toLong()
  }

  /** `POST /command` body: the command plist nested as `params.data`. */
  fun command(command: Map<String, Any>): ByteArray =
    AirPlayPlist.encode(mapOf("params" to mapOf("data" to AirPlayPlist.encode(command))))

  /**
   * Queue [url] as the link's single item. HLS goes in as `streaming`
   * (receivers reject a playlist queued as `file`); anything else as `file`
   * with an explicit start position.
   */
  fun insertItem(uuid: String, url: String, hls: Boolean, startMs: Long, bundleId: String): Map<String, Any> {
    val item = mutableMapOf<String, Any>(
      "uuid" to uuid,
      "Content-Location" to url,
      "playbackRestrictions" to 0,
      "referenceRestrictions" to 3,
      "supportsIntegratedTimeline" to false,
      "allowedCommonMediaClientDataKeys" to 0,
      "snapTimeToPausePlayback" to false,
      "clientBundleID" to bundleId,
    )
    if (hls) {
      val zero = mapOf("flags" to 0, "value" to 0, "epoch" to 0, "timescale" to 0)
      item["mediaType"] = "streaming"
      item["timeToPausePlayback"] = zero
      item["timeToPauseBuffering"] = zero
    } else {
      item["mediaType"] = "file"
      item["Start-Position"] = time(startMs.coerceAtLeast(0))
    }
    return mapOf("type" to "insertPlayQueueItem", "item" to item)
  }

  /** Hold the last frame at the end instead of advancing the receiver's own queue. */
  fun actionAtItemEnd(): Map<String, Any> =
    mapOf("type" to "setProperty", "property" to "actionAtItemEnd", "value" to 1)

  fun setRate(rate: Double): Map<String, Any> = mapOf("type" to "setRate", "rate" to rate)

  fun playbackInfo(messageId: Long): Map<String, Any> =
    mapOf("type" to "playbackInfo", "kind" to "request", "messageID" to messageId)

  fun seek(uuid: String, positionMs: Long, messageId: Long): Map<String, Any> = mapOf(
    "type" to "seek",
    "kind" to "request",
    "messageID" to messageId,
    "item" to mapOf("uuid" to uuid),
    "time" to time(positionMs.coerceAtLeast(0)),
  )

  fun stop(): Map<String, Any> = mapOf("type" to "stop")

  private fun time(ms: Long) = mapOf("flags" to 1, "value" to ms, "epoch" to 0, "timescale" to 1000)

  // ---- events ----

  sealed class Event {
    /** `playbackState`: playing / paused / loading / stopped. */
    data class State(
      val name: String,
      val reason: String?,
      val positionMs: Long?,
      val durationMs: Long?,
    ) : Event()

    /** Answer to [playbackInfo]. */
    data class Info(val positionMs: Long?, val durationMs: Long?, val rate: Double?) : Event()

    /** Answer to [seek]. */
    data class SeekDone(val messageId: Long?, val positionMs: Long?) : Event()

    /** The item reached its end. */
    object ItemEnded : Event()

    /** The receiver failed the item. */
    data class Failed(val message: String) : Event()

    /** Anything else (time ranges, buffering hints, …). */
    object Other : Event()
  }

  fun parseEvent(body: ByteArray): Event {
    val outer = runCatching { AirPlayPlist.decode(body) }.getOrNull() as? Map<*, *> ?: return Event.Other
    val data = (outer["params"] as? Map<*, *>)?.get("data") as? ByteArray
    val msg = if (data != null) runCatching { AirPlayPlist.decode(data) }.getOrNull() as? Map<*, *> ?: return Event.Other
    else outer
    return parseMessage(msg)
  }

  internal fun parseMessage(msg: Map<*, *>): Event {
    val type = msg["type"] as? String
    val name = msg["name"] as? String
    errorText(msg)?.let { return Event.Failed(it) }
    return when {
      type == "playbackState" && name != null -> {
        val params = msg["params"] as? Map<*, *>
        Event.State(
          name = name,
          reason = msg["reason"] as? String,
          positionMs = millis(params?.get("position")),
          durationMs = millis(params?.get("duration")),
        )
      }
      type == "notification" && name == "itemPlayedToEnd" -> Event.ItemEnded
      type == "notification" && (name == "itemFailedToPlayToEnd" || name == "itemFailed") ->
        Event.Failed(name)
      type == "seek" -> Event.SeekDone(
        messageId = (msg["messageID"] as? Number)?.toLong(),
        positionMs = millis(msg["position"]),
      )
      msg["info"] is Map<*, *> -> {
        val info = msg["info"] as Map<*, *>
        Event.Info(
          positionMs = millis(info["position"]),
          durationMs = millis(info["duration"]),
          rate = (info["rate"] as? Number)?.toDouble(),
        )
      }
      else -> Event.Other
    }
  }

  private fun errorText(msg: Map<*, *>): String? {
    val error = msg["error"] ?: (msg["params"] as? Map<*, *>)?.get("error") ?: return null
    return when (error) {
      is Map<*, *> -> listOfNotNull(error["code"], error["domain"], error["description"])
        .joinToString(" ").ifEmpty { "receiver error" }
      else -> error.toString()
    }
  }

  /** CMTime dict (or plain seconds) → ms; null when absent or invalid. */
  internal fun millis(value: Any?): Long? {
    if (value is Number) {
      val ms = value.toDouble() * 1000
      return if (ms.isFinite() && ms >= 0) ms.toLong() else null
    }
    val map = value as? Map<*, *> ?: return null
    val flags = (map["flags"] as? Number)?.toLong() ?: return null
    val scale = (map["timescale"] as? Number)?.toDouble() ?: return null
    val ticks = (map["value"] as? Number)?.toDouble() ?: return null
    if (flags and 1L == 0L || scale <= 0) return null
    val ms = ticks * 1000 / scale
    return if (ms.isFinite() && ms >= 0) ms.toLong() else null
  }
}
