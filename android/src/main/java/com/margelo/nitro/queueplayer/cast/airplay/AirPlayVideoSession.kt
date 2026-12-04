package com.margelo.nitro.queueplayer.cast.airplay

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.media3.common.Player
import com.margelo.nitro.queueplayer.cast.CastBackends
import com.margelo.nitro.queueplayer.cast.CastMediaItem
import com.margelo.nitro.queueplayer.cast.CastSession
import com.margelo.nitro.queueplayer.cast.RemoteEndReason
import com.margelo.nitro.queueplayer.cast.RemoteMediaError
import com.margelo.nitro.queueplayer.cast.RemotePlaybackState
import com.margelo.nitro.queueplayer.cast.RemoteRepeatMode
import com.margelo.nitro.queueplayer.cast.http.MediaServerHandle
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * AirPlay video mode: the receiver plays video tracks from their URLs while
 * the phone shows nothing. Registered with `PlaybackStateRouter` like a
 * Chromecast session, so transport, progress, track changes and the media
 * notification follow the receiver.
 *
 * Only video items play here. When the current item becomes an audio track
 * (the video ended, or a skip landed on audio), the session hands it to
 * [onAudioItem] and `CastManager` resumes the AirPlay audio stream, which
 * shows the track's artwork on the receiver. Each video item gets its own
 * link because a receiver replays its first item when a second is queued on
 * the same link.
 *
 * Threading: all state lives on one worker thread. A per-link reader thread
 * only parses events and posts them to the worker, tagged with the link
 * generation so events from a replaced link are dropped.
 */
internal class AirPlayVideoSession(
  private val context: Context,
  private val links: AirPlayVideoLink.Factory,
  private val receiverDeviceId: String,
  /** Stop the AirPlay audio stream; called on the worker before the first link opens. */
  private val releaseAudio: () -> Unit,
  /** The current item is an audio track (or video failed): stream it as audio. */
  private val onAudioItem: (index: Int, playWhenReady: Boolean) -> Unit,
  private val worker: ScheduledExecutorService =
    Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "AirPlayVideo") },
  private val mainHandler: Handler? = Handler(Looper.getMainLooper()),
) : CastSession.RemotePlayer() {

  private val queue = ArrayList<CastMediaItem>()
  private var link: AirPlayVideoLink? = null
  private var reader: Thread? = null
  private var generation = 0
  private var streamId = 0L
  private var itemUuid: String? = null
  private var wantsPlay = false
  private var rate = 1.0
  private var repeat = RemoteRepeatMode.OFF
  private var messageId = 0L
  private var pendingSeekId: Long? = null
  private var ended = false
  private var receiverStopped = false
  private var audioReleased = false
  private var ticks = 0
  private var keepAliveFailures = 0
  private var ticker: ScheduledFuture<*>? = null
  private var mediaServer: MediaServerHandle? = null
  private val sessionId = "airplay-video-" + UUID.randomUUID()

  @Volatile private var closed = false
  @Volatile private var exitedToAudio = false

  private val _state = MutableStateFlow(RemotePlaybackState.IDLE)
  private val _position = MutableStateFlow(0L)
  private val _duration = MutableStateFlow(0L)
  private val _index = MutableStateFlow(-1)
  private val _ended = MutableSharedFlow<RemoteEndReason>(extraBufferCapacity = 8)
  private val _errors = MutableSharedFlow<RemoteMediaError>(extraBufferCapacity = 8)
  private val _seeks = MutableSharedFlow<Long>(extraBufferCapacity = 8)

  override val state: StateFlow<RemotePlaybackState> = _state
  override val positionMs: StateFlow<Long> = _position
  override val durationMs: StateFlow<Long> = _duration
  override val currentTrackIndex: StateFlow<Int> = _index
  override val endedReason: SharedFlow<RemoteEndReason> = _ended
  override val mediaError: SharedFlow<RemoteMediaError> = _errors
  override val seekCompleted: SharedFlow<Long> = _seeks

  @Volatile override var hasReportedState = false
    private set

  override val resumesLocalOnClose: Boolean
    get() = !exitedToAudio

  // ---- MediaSession facade ----

  /** Read by [AirPlayVideoPlayer] on the main thread. */
  internal data class Snapshot(
    val items: List<CastMediaItem> = emptyList(),
    val index: Int = -1,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val state: RemotePlaybackState = RemotePlaybackState.IDLE,
    val playWhenReady: Boolean = false,
    val rate: Float = 1f,
  )

  @Volatile internal var snapshot = Snapshot()
    private set

  private var facade: AirPlayVideoPlayer? = null

  override val mediaSessionPlayer: Player?
    get() = mainHandler?.let { facade ?: AirPlayVideoPlayer(this).also { facade = it } }

  private fun publish() {
    snapshot = Snapshot(
      items = queue.toList(),
      index = _index.value,
      positionMs = _position.value,
      durationMs = _duration.value,
      state = _state.value,
      playWhenReady = wantsPlay,
      rate = rate.toFloat(),
    )
    mainHandler?.post { facade?.refresh() }
  }

  // ---- RemotePlayer ----

  override suspend fun load(
    items: List<CastMediaItem>,
    startIndex: Int,
    startPositionMs: Long,
    playWhenReady: Boolean,
  ) = onWorker {
    queue.clear()
    queue.addAll(items)
    if (queue.isEmpty()) stopInternal()
    else startItem(startIndex.coerceIn(queue.indices), startPositionMs, playWhenReady)
  }

  override fun play() = post {
    wantsPlay = true
    val index = _index.value.coerceAtLeast(0)
    when {
      link == null || receiverStopped -> startItem(index, _position.value, true)
      ended -> startItem(index, 0, true)
      else -> send(AirPlayVideoProtocol.setRate(rate))
    }
  }

  override fun pause() = post {
    wantsPlay = false
    if (link != null) send(AirPlayVideoProtocol.setRate(0.0))
    if (_state.value == RemotePlaybackState.PLAYING) _state.value = RemotePlaybackState.PAUSED
  }

  override fun stop() = post { stopInternal() }

  override fun seekTo(positionMs: Long) = post {
    val target = positionMs.coerceAtLeast(0)
    _position.value = target
    val uuid = itemUuid
    if (link != null && uuid != null) {
      ended = false
      val id = ++messageId
      pendingSeekId = id
      send(AirPlayVideoProtocol.seek(uuid, target, id))
    }
  }

  override fun queueNext() = post {
    val next = nextIndex(fromEnd = false)
    if (next >= 0) startItem(next, 0, wantsPlay)
  }

  override fun queuePrev() = post {
    if (queue.isEmpty()) return@post
    startItem((_index.value - 1).coerceAtLeast(0), 0, wantsPlay)
  }

  override fun skipToQueueIndex(index: Int) = post {
    if (index in queue.indices) startItem(index, 0, wantsPlay)
  }

  override suspend fun queueInsert(items: List<CastMediaItem>, beforeIndex: Int?) = onWorker {
    val at = beforeIndex?.takeIf { it in 0..queue.size } ?: queue.size
    queue.addAll(at, items)
    if (_index.value >= at) _index.value += items.size
  }

  override suspend fun queueRemove(indices: List<Int>) = onWorker {
    val current = _index.value
    val removed = indices.distinct().filter { it in queue.indices }.sortedDescending()
    removed.forEach { queue.removeAt(it) }
    val shifted = current - removed.count { it < current }
    when {
      current !in removed -> _index.value = shifted
      queue.isEmpty() -> { stopInternal(); _index.value = -1 }
      else -> startItem(shifted.coerceAtMost(queue.lastIndex), 0, wantsPlay)
    }
  }

  override suspend fun queueMove(fromIndex: Int, toIndex: Int) = onWorker {
    if (fromIndex !in queue.indices || toIndex !in queue.indices) return@onWorker
    queue.add(toIndex, queue.removeAt(fromIndex))
    val current = _index.value
    _index.value = when {
      current == fromIndex -> toIndex
      fromIndex < current && toIndex >= current -> current - 1
      fromIndex > current && toIndex <= current -> current + 1
      else -> current
    }
  }

  override suspend fun queueClear() = onWorker {
    stopInternal()
    queue.clear()
    _index.value = -1
  }

  override fun setPlaybackRate(rate: Float) = post {
    if (!rate.isFinite() || rate <= 0f) return@post
    this.rate = rate.toDouble()
    if (link != null && wantsPlay) send(AirPlayVideoProtocol.setRate(this.rate))
  }

  override fun setRepeatMode(mode: RemoteRepeatMode) = post { repeat = mode }

  /** The TV's own volume applies to video; the AirPlay volume belongs to the audio stream. */
  override fun setVolume(value: Float) = Unit

  override fun close() {
    if (closed) return
    closed = true
    runCatching {
      worker.execute {
        closeLink()
        mediaServer?.close()
        mediaServer = null
        publish()
      }
    }
    worker.shutdown()
    mainHandler?.post { facade?.release() }
  }

  // ---- item lifecycle (worker) ----

  private fun startItem(index: Int, positionMs: Long, play: Boolean) {
    if (closed || exitedToAudio || index !in queue.indices) return
    val item = queue[index]
    _index.value = index
    _position.value = positionMs.coerceAtLeast(0)
    _duration.value = item.durationMs ?: 0
    wantsPlay = play
    ended = false
    receiverStopped = false
    pendingSeekId = null

    if (!item.isVideo) {
      exitToAudio(index, play)
      return
    }

    closeLink()
    _state.value = RemotePlaybackState.LOADING
    publish()
    try {
      if (!audioReleased) {
        audioReleased = true
        releaseAudio()
      }
      val url = mediaUrl(item)
      val opened = links.open()
      link = opened
      val gen = ++generation
      val setup = opened.request(
        "SETUP", null,
        AirPlayVideoProtocol.streamSetup(UUID.randomUUID().toString().uppercase(), receiverDeviceId),
      )
      if (setup.status != 200) throw IOException("stream SETUP returned ${setup.status}")
      streamId = AirPlayVideoProtocol.parseStreamId(setup.body)
        ?: throw IOException("stream SETUP returned no streamID")
      val uuid = UUID.randomUUID().toString().uppercase()
      itemUuid = uuid
      val hls = isHls(item, url)
      command(AirPlayVideoProtocol.insertItem(uuid, url, hls, positionMs, context.packageName))
      command(AirPlayVideoProtocol.actionAtItemEnd())
      if (hls && positionMs > 0) {
        val id = ++messageId
        command(AirPlayVideoProtocol.seek(uuid, positionMs, id))
      }
      command(AirPlayVideoProtocol.setRate(if (play) rate else 0.0))
      startReader(opened, gen)
      startTicker()
      Log.i(TAG, "Playing item $index on receiver (${if (hls) "HLS" else "file"})")
    } catch (t: Throwable) {
      // The receiver could not play this video. Its audio still can: hand
      // the item to the AirPlay audio stream instead of going silent.
      Log.w(TAG, "Video item $index failed on receiver; streaming its audio instead", t)
      _errors.tryEmit(RemoteMediaError(-1, t.message))
      closeLink()
      exitToAudio(index, play)
    }
    publish()
  }

  private fun exitToAudio(index: Int, play: Boolean) {
    if (exitedToAudio || closed) return
    closeLink()
    exitedToAudio = true
    _index.value = index
    _position.value = 0
    publish()
    Log.i(TAG, "Item $index plays as AirPlay audio")
    onAudioItem(index, play)
  }

  private fun stopInternal() {
    wantsPlay = false
    closeLink()
    _state.value = RemotePlaybackState.IDLE
    publish()
  }

  private fun closeLink() {
    generation++
    ticker?.cancel(false)
    ticker = null
    val current = link ?: return
    link = null
    itemUuid = null
    keepAliveFailures = 0
    runCatching { current.request("POST", "/command", AirPlayVideoProtocol.command(AirPlayVideoProtocol.stop()), streamHeaders()) }
    val thread = reader
    reader = null
    thread?.join(READER_JOIN_MS)
    current.shutdown()
    thread?.join(READER_JOIN_MS)
    current.release()
  }

  // ---- events ----

  private fun startReader(link: AirPlayVideoLink, gen: Int) {
    reader = Thread({
      while (!closed && gen == generation) {
        val body = try {
          link.nextEvent(EVENT_POLL_MS)
        } catch (e: IOException) {
          post { if (gen == generation) onLinkLost("event channel closed") }
          return@Thread
        } catch (t: Throwable) {
          Log.w(TAG, "Event reader failed", t)
          return@Thread
        }
        if (body != null) {
          val event = AirPlayVideoProtocol.parseEvent(body)
          if (event !is AirPlayVideoProtocol.Event.Other) post { if (gen == generation) handle(event) }
        }
      }
    }, "AirPlayVideoEvents").apply { isDaemon = true; start() }
  }

  internal fun handle(event: AirPlayVideoProtocol.Event) {
    when (event) {
      is AirPlayVideoProtocol.Event.State -> {
        event.positionMs?.let { _position.value = it }
        event.durationMs?.takeIf { it > 0 }?.let { _duration.value = it }
        when (event.name) {
          "playing" -> {
            wantsPlay = true
            receiverStopped = false
            report(RemotePlaybackState.PLAYING)
          }
          "paused" -> if (!ended) {
            wantsPlay = false
            report(RemotePlaybackState.PAUSED)
          }
          "loading" -> report(RemotePlaybackState.BUFFERING)
          "stopped" -> if (event.reason == "ended") {
            onItemEnded()
          } else if (!ended) {
            // Stopped from the TV (e.g. its Back button): play() restarts it.
            receiverStopped = true
            wantsPlay = false
            report(RemotePlaybackState.PAUSED)
          }
        }
      }
      is AirPlayVideoProtocol.Event.Info -> {
        event.positionMs?.let { _position.value = it }
        event.durationMs?.takeIf { it > 0 }?.let { _duration.value = it }
      }
      is AirPlayVideoProtocol.Event.SeekDone -> {
        event.positionMs?.let { _position.value = it }
        if (event.messageId != null && event.messageId == pendingSeekId) {
          pendingSeekId = null
          _seeks.tryEmit(_position.value)
        }
      }
      AirPlayVideoProtocol.Event.ItemEnded -> onItemEnded()
      is AirPlayVideoProtocol.Event.Failed -> {
        Log.w(TAG, "Receiver failed item ${_index.value}: ${event.message}")
        _errors.tryEmit(RemoteMediaError(-1, event.message))
        val index = _index.value
        if (index in queue.indices) exitToAudio(index, wantsPlay)
      }
      AirPlayVideoProtocol.Event.Other -> Unit
    }
    publish()
  }

  private fun report(state: RemotePlaybackState) {
    hasReportedState = true
    _state.value = state
  }

  private fun onItemEnded() {
    if (ended) return
    ended = true
    val next = nextIndex(fromEnd = true)
    if (next >= 0) {
      startItem(next, 0, true)
    } else {
      wantsPlay = false
      report(RemotePlaybackState.ENDED)
      _ended.tryEmit(RemoteEndReason.FINISHED)
    }
  }

  private fun nextIndex(fromEnd: Boolean): Int {
    val current = _index.value
    return when {
      fromEnd && repeat == RemoteRepeatMode.SINGLE -> current
      current + 1 in queue.indices -> current + 1
      repeat == RemoteRepeatMode.ALL && queue.isNotEmpty() -> 0
      else -> -1
    }
  }

  private fun onLinkLost(reason: String) {
    if (closed || exitedToAudio) return
    Log.w(TAG, "Video link lost: $reason")
    closeLink()
    report(RemotePlaybackState.ERROR)
    _ended.tryEmit(RemoteEndReason.ERROR)
    publish()
    deathListener?.invoke("network: $reason")
  }

  // ---- keep-alive + position polling ----

  private fun startTicker() {
    ticker?.cancel(false)
    ticks = 0
    ticker = worker.scheduleWithFixedDelay({ tick() }, TICK_MS, TICK_MS, TimeUnit.MILLISECONDS)
  }

  private fun tick() {
    val current = link ?: return
    try {
      if (ticks++ % 2 == 1) {
        val reply = current.request("POST", "/feedback")
        if (reply.status >= 500) throw IOException("feedback ${reply.status}")
      } else {
        command(AirPlayVideoProtocol.playbackInfo(++messageId))
      }
      keepAliveFailures = 0
    } catch (t: Throwable) {
      if (++keepAliveFailures >= MAX_KEEPALIVE_FAILURES) onLinkLost("keep-alive failed: ${t.message}")
    }
  }

  // ---- helpers ----

  private fun streamHeaders() = mapOf("X-Apple-StreamID" to streamId.toString())

  private fun command(command: Map<String, Any>) {
    val current = link ?: throw IOException("no video link")
    val reply = current.request("POST", "/command", AirPlayVideoProtocol.command(command), streamHeaders())
    if (reply.status != 200) throw IOException("command ${command["type"]} returned ${reply.status}")
  }

  /** Fire-and-forget command from a transport call; a dead link surfaces via keep-alive. */
  private fun send(command: Map<String, Any>) {
    runCatching { command(command) }.onFailure { Log.w(TAG, "command ${command["type"]} failed", it) }
  }

  private fun mediaUrl(item: CastMediaItem): String {
    val scheme = item.uri.scheme?.lowercase()
    if (scheme == "http" || scheme == "https") return item.uri.toString()
    if (scheme != null && scheme != "file") throw IOException("Unsupported URI scheme '$scheme' for AirPlay video")
    val file = File(item.uri.path ?: throw IOException("Local URI has no path"))
    if (!file.isFile) throw IOException("Local file does not exist: ${file.path}")
    val server = CastBackends.localMediaServer
    val handle = mediaServer ?: server.acquire(sessionId, context).also { mediaServer = it }
    val address = server.currentLanAddress ?: throw IOException("No LAN address to serve local video")
    return handle.register(file, address, item.contentType)
  }

  private fun isHls(item: CastMediaItem, url: String): Boolean =
    item.contentType?.contains("mpegurl", ignoreCase = true) == true ||
      (item.uri.path ?: url).substringBefore('?').endsWith(".m3u8", ignoreCase = true)

  private fun post(block: () -> Unit) {
    if (closed) return
    runCatching {
      worker.execute {
        if (closed) return@execute
        try {
          block()
        } catch (t: Throwable) {
          Log.w(TAG, "AirPlay video operation failed", t)
        }
        publish()
      }
    }
  }

  private suspend fun onWorker(block: () -> Unit) {
    check(!closed) { "AirPlay video session is closed" }
    val done = CompletableDeferred<Unit>()
    worker.execute {
      try {
        block()
        publish()
        done.complete(Unit)
      } catch (t: Throwable) {
        done.completeExceptionally(t)
      }
    }
    done.await()
  }

  private companion object {
    const val TAG = "AirPlayVideoSession"
    const val TICK_MS = 1000L
    const val EVENT_POLL_MS = 500
    const val READER_JOIN_MS = 2000L
    const val MAX_KEEPALIVE_FAILURES = 3
  }
}
