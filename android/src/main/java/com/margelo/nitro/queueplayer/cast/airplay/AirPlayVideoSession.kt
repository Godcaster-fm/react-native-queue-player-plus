package com.margelo.nitro.queueplayer.cast.airplay

import android.content.Context
import com.margelo.nitro.queueplayer.cast.*
import com.margelo.nitro.queueplayer.cast.http.MediaServerHandle
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow

/** Receiver-decoded playback using AirPlay's type-130 unified media stream.
 * Native control and event sockets, including teardown, have a single owner thread.
 */
internal class AirPlayVideoSession(
  private val context: Context,
  private val transport: AirPlayVideoTransport,
) : CastSession.RemotePlayer() {
  constructor(context: Context, handle: Long) : this(context, NativeAirPlayVideoTransport(handle))

  private val dispatcher = Executors.newSingleThreadExecutor { r -> Thread(r, "AirPlayVideo") }.asCoroutineDispatcher()
  private val scope = CoroutineScope(SupervisorJob() + dispatcher)
  private val closed = AtomicBoolean(false)
  private val clientId = UUID.randomUUID().toString().uppercase()
  private var streamId = 0L
  private var server: MediaServerHandle? = null
  private val queue = mutableListOf<CastMediaItem>()
  private var itemId: String? = null
  private var rate = 1f
  private var wantsPlay = false
  private var repeatMode = RemoteRepeatMode.OFF
  private var seekId = 0L
  private var pendingSeek = false
  private var completed = false
  override val state = MutableStateFlow(RemotePlaybackState.IDLE)
  override val positionMs = MutableStateFlow(0L)
  override val durationMs = MutableStateFlow(0L)
  override val currentTrackIndex = MutableStateFlow(-1)
  override val endedReason = MutableSharedFlow<RemoteEndReason>(extraBufferCapacity = 8)
  override val mediaError = MutableSharedFlow<RemoteMediaError>(extraBufferCapacity = 8)
  override val seekCompleted = MutableSharedFlow<Long>(extraBufferCapacity = 8)
  @Volatile override var hasReportedState = false
    private set

  internal data class Snapshot(
    val items: List<CastMediaItem> = emptyList(), val index: Int = -1,
    val position: Long = 0, val duration: Long = 0,
    val state: RemotePlaybackState = RemotePlaybackState.IDLE,
    val playing: Boolean = false, val rate: Float = 1f,
  )
  @Volatile internal var snapshot = Snapshot()
    private set
  private val main = android.os.Handler(android.os.Looper.getMainLooper())
  private var sessionPlayer: AirPlayVideoPlayer? = null
  override val mediaSessionPlayer: androidx.media3.common.Player
    get() = sessionPlayer ?: AirPlayVideoPlayer(this).also { sessionPlayer = it }
  private fun publish() {
    snapshot = Snapshot(queue.toList(), currentTrackIndex.value, positionMs.value,
      durationMs.value, state.value,
      state.value == RemotePlaybackState.PLAYING || (state.value in listOf(RemotePlaybackState.LOADING, RemotePlaybackState.BUFFERING) && wantsPlay), rate)
    main.post { sessionPlayer?.refresh() }
  }

  private val polling = scope.launch {
    var ticks = 0
    while (isActive && !closed.get()) {
      try {
        // Drain bounded batches so command and teardown jobs cannot starve.
        for (i in 0 until 32) {
          val bytes = transport.event() ?: break
          if (bytes.isNotEmpty()) receive(bytes)
        }
        if (streamId != 0L && ticks % 10 == 0) command(mapOf("type" to "playbackInfo"))
        if (ticks++ % 20 == 0) transport.request(2, streamId, null)
      } catch (t: Exception) { fail(t); break }
      publish()
      delay(100)
    }
  }

  private fun command(value: Map<String, Any>) {
    val body = AirPlayPlist.encode(mapOf("params" to mapOf("data" to AirPlayPlist.encode(value))))
    transport.request(1, streamId, body)
  }

  private fun setup() {
    if (streamId != 0L) return
    val body = AirPlayPlist.encode(mapOf("streams" to listOf(mapOf(
      "clientUUID" to clientId,
      "clientTypeUUID" to "A6B27562-B43A-4F2D-B75F-82391E250194",
      "channelID" to "$clientId-RCS-1", "controlType" to 1, "type" to 130,
    ))))
    val reply = AirPlayPlist.decode(transport.request(0, 0, body)) as Map<*, *>
    val stream = (reply["streams"] as? List<*>)?.firstOrNull() as? Map<*, *>
    streamId = (stream?.get("streamID") as? Number)?.toLong() ?: error("AirPlay receiver returned no media stream")
    check(streamId != 0L)
  }

  private fun mediaUrl(item: CastMediaItem): String = when (item.uri.scheme?.lowercase()) {
    "http", "https" -> item.uri.toString()
    "file", null -> {
      val service = CastBackends.localMediaServer
      val mediaServer = server ?: service.acquire(clientId, context).also { server = it }
      val address = service.currentLanAddress ?: error("No LAN address available for AirPlay")
      mediaServer.register(File(requireNotNull(item.uri.path)), address, item.contentType)
    }
    else -> error("AirPlay cannot fetch ${item.uri.scheme} media")
  }

  private fun start(index: Int, position: Long = 0, playing: Boolean = wantsPlay) {
    val item = queue.getOrNull(index) ?: return
    val url = mediaUrl(item)
    setup()
    if (itemId != null) command(mapOf("type" to "stop"))
    val uuid = UUID.randomUUID().toString().uppercase()
    val properties = mutableMapOf<String, Any>("uuid" to uuid)
    val hls = item.uri.path?.endsWith(".m3u8", true) == true || item.contentType?.contains("mpegurl", true) == true
    if (hls) properties["HLS-Content-Location"] = url
    else { properties["mediaType"] = "file"; properties["Content-Location"] = url }
    if (position > 0) properties["Start-Position"] = time(position)
    itemId = uuid
    completed = false
    pendingSeek = false
    wantsPlay = playing
    currentTrackIndex.value = index
    positionMs.value = position.coerceAtLeast(0)
    durationMs.value = item.durationMs ?: 0
    state.value = RemotePlaybackState.LOADING
    command(mapOf("type" to "insertPlayQueueItem", "item" to properties))
    command(mapOf("type" to "setProperty", "property" to "actionAtItemEnd", "value" to 1))
    command(mapOf("type" to "setProperty", "property" to "isInterestedInDateRange", "value" to true, "item" to mapOf("uuid" to uuid)))
    sendRate()
  }

  private fun sendRate() = command(mapOf("type" to "setRate", "rate" to if (wantsPlay) rate.toDouble() else 0.0))
  private fun submit(block: () -> Unit) {
    if (closed.get()) return
    scope.launch {
      if (!closed.get()) try { block(); publish() } catch (t: Exception) { fail(t) }
    }
  }
  private suspend fun mutate(block: () -> Unit) = withContext(dispatcher) {
    check(!closed.get()) { "AirPlay session is closed" }
    try { block(); publish() } catch (t: Exception) { fail(t); throw t }
  }

  override suspend fun load(items: List<CastMediaItem>, startIndex: Int, startPositionMs: Long, playWhenReady: Boolean) = mutate {
    queue.clear(); queue.addAll(items)
    if (items.isEmpty()) stopInternal()
    else start(startIndex.coerceIn(queue.indices), startPositionMs, playWhenReady)
  }
  override fun play() = submit {
    wantsPlay = true
    if (itemId == null || completed) start(currentTrackIndex.value.coerceAtLeast(0), playing = true) else sendRate()
  }
  override fun pause() = submit { wantsPlay = false; if (itemId != null) sendRate() }
  private fun stopInternal() {
    if (streamId != 0L) command(mapOf("type" to "stop"))
    itemId = null; wantsPlay = false; positionMs.value = 0; state.value = RemotePlaybackState.IDLE
  }
  override fun stop() = submit { stopInternal() }
  override fun seekTo(positionMs: Long) = submit {
    val id = itemId ?: return@submit
    command(mapOf("type" to "seek", "time" to time(positionMs.coerceAtLeast(0)), "item" to mapOf("uuid" to id), "SeekID" to ++seekId))
    pendingSeek = true
    completed = false
    sendRate()
  }
  override fun queueNext() = submit {
    val next = currentTrackIndex.value + 1
    if (next in queue.indices) start(next) else if (repeatMode == RemoteRepeatMode.ALL && queue.isNotEmpty()) start(0)
  }
  override fun queuePrev() = submit { if (queue.isNotEmpty()) start((currentTrackIndex.value - 1).coerceAtLeast(0)) }
  override fun skipToQueueIndex(index: Int) = submit { start(index) }
  override suspend fun queueInsert(items: List<CastMediaItem>, beforeIndex: Int?) = mutate {
    val index = beforeIndex?.takeIf { it in 0..queue.size } ?: queue.size
    queue.addAll(index, items)
    if (currentTrackIndex.value >= index) currentTrackIndex.value += items.size
  }
  override suspend fun queueRemove(indices: List<Int>) = mutate {
    val oldIndex = currentTrackIndex.value
    val removed = indices.distinct().filter { it in queue.indices }.sortedDescending()
    removed.forEach(queue::removeAt)
    val newIndex = oldIndex - removed.count { it < oldIndex }
    if (oldIndex in removed) {
      if (queue.isEmpty()) { stopInternal(); currentTrackIndex.value = -1 }
      else start(newIndex.coerceAtMost(queue.lastIndex))
    } else currentTrackIndex.value = newIndex
  }
  override suspend fun queueMove(fromIndex: Int, toIndex: Int) = mutate {
    if (fromIndex !in queue.indices || toIndex !in queue.indices) return@mutate
    val current = currentTrackIndex.value
    queue.add(toIndex, queue.removeAt(fromIndex))
    currentTrackIndex.value = when {
      current == fromIndex -> toIndex
      fromIndex < current && toIndex >= current -> current - 1
      fromIndex > current && toIndex <= current -> current + 1
      else -> current
    }
  }
  override suspend fun queueClear() = mutate { stopInternal(); queue.clear(); currentTrackIndex.value = -1 }
  override fun setPlaybackRate(rate: Float) = submit {
    require(rate.isFinite() && rate > 0)
    this.rate = rate
    if (itemId != null) sendRate()
  }
  override fun setRepeatMode(mode: RemoteRepeatMode) = submit { repeatMode = mode }
  // Unified video receivers use their TV/remote volume; RAOP volume is audio-stream-only.
  override fun setVolume(value: Float) = Unit

  private fun receive(bytes: ByteArray) {
    val envelope = AirPlayPlist.decode(bytes) as? Map<*, *> ?: return
    val data = (envelope["params"] as? Map<*, *>)?.get("data") as? ByteArray ?: return
    val message = AirPlayPlist.decode(data) as? Map<*, *> ?: return
    val info = (message["info"] ?: message["params"]) as? Map<*, *> ?: message
    val id = ((message["item"] ?: info["item"]) as? Map<*, *>)?.get("uuid")
    if (itemId == null || (id != null && id != itemId)) return
    val error = info["error"] ?: message["error"]
    if (error != null) throw IllegalStateException("AirPlay receiver media error: $error")
    milliseconds(info["position"])?.let { positionMs.value = it }
    milliseconds(info["duration"])?.let { durationMs.value = it }
    val name = info["playbackState"] ?: if (message["type"] == "playbackState") message["name"] else null
    val reported = when (name) {
      "playing" -> RemotePlaybackState.PLAYING
      "paused" -> RemotePlaybackState.PAUSED
      "loading" -> RemotePlaybackState.BUFFERING
      "ended", "finished" -> RemotePlaybackState.ENDED
      else -> null
    }
    if (reported != null) { hasReportedState = true; state.value = reported }
    if (message["name"] == "timeJumped" && pendingSeek) {
      pendingSeek = false; seekCompleted.tryEmit(positionMs.value)
    }
    val atEnd = wantsPlay && durationMs.value > 0 && positionMs.value >= durationMs.value - 100 && reported == RemotePlaybackState.PAUSED
    if (!completed && (atEnd || reported == RemotePlaybackState.ENDED || message["name"] == "didPlayToEndTime")) {
      completed = true
      val next = when {
        repeatMode == RemoteRepeatMode.SINGLE -> currentTrackIndex.value
        currentTrackIndex.value < queue.lastIndex -> currentTrackIndex.value + 1
        repeatMode == RemoteRepeatMode.ALL -> 0
        else -> -1
      }
      if (next >= 0 && wantsPlay) start(next)
      else { state.value = RemotePlaybackState.ENDED; endedReason.tryEmit(RemoteEndReason.FINISHED) }
    }
  }

  private fun fail(t: Exception) {
    if (closed.get()) return
    state.value = RemotePlaybackState.ERROR
    hasReportedState = true
    mediaError.tryEmit(RemoteMediaError(-1, t.message))
    endedReason.tryEmit(RemoteEndReason.ERROR)
    deathListener?.invoke("network: ${t.message}")
    close()
  }

  override fun close() {
    if (!closed.compareAndSet(false, true)) return
    polling.cancel()
    scope.launch {
      try {
        if (streamId != 0L) runCatching { command(mapOf("type" to "stop")) }
        transport.disconnect()
      } finally {
        transport.destroy()
        server?.close()
        scope.cancel()
        dispatcher.close()
      }
    }
  }

  companion object {
    private fun time(ms: Long) = mapOf("value" to ms, "timescale" to 1000, "flags" to 1, "epoch" to 0)
    internal fun milliseconds(value: Any?): Long? {
      if (value is Number) return (value.toDouble() * 1000).takeIf { it.isFinite() && it >= 0 }?.toLong()
      val map = value as? Map<*, *> ?: return null
      val flags = (map["flags"] as? Number)?.toLong() ?: 1
      val scale = (map["timescale"] as? Number)?.toDouble() ?: return null
      val ticks = (map["value"] as? Number)?.toDouble() ?: return null
      return (ticks * 1000 / scale).takeIf { flags and 1L != 0L && scale > 0 && it.isFinite() && it >= 0 }?.toLong()
    }
  }
}

/** Small transport boundary also used to exercise queue/event races without JNI. */
internal interface AirPlayVideoTransport {
  fun request(operation: Int, streamId: Long, body: ByteArray?): ByteArray
  fun event(): ByteArray?
  fun disconnect()
  fun destroy()
}

private class NativeAirPlayVideoTransport(private val handle: Long) : AirPlayVideoTransport {
  override fun request(operation: Int, streamId: Long, body: ByteArray?): ByteArray =
    AirPlay2JNI.nativeAp2VideoRequest(handle, operation, streamId, body)
  override fun event(): ByteArray? = AirPlay2JNI.nativeAp2VideoEvent(handle)
  override fun disconnect() = AirPlay2JNI.nativeAp2Disconnect(handle)
  override fun destroy() = AirPlay2JNI.nativeAp2Destroy(handle)
}
