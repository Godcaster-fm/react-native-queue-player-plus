package com.margelo.nitro.queueplayer.cast.airplay

import android.os.Looper
import androidx.media3.common.*
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.margelo.nitro.queueplayer.cast.*

/** MediaSession facade: no decoder or video surface exists on the sender. */
internal class AirPlayVideoPlayer(private val remote: AirPlayVideoSession) : SimpleBasePlayer(Looper.getMainLooper()) {
  private var released = false
  fun refresh() { if (!released) invalidateState() }

  override fun getState(): State {
    val snapshot = remote.snapshot
    val playlist = snapshot.items.mapIndexed { index, item ->
      val duration = if (index == snapshot.index) snapshot.duration else item.durationMs ?: 0
      MediaItemData.Builder("$index:${item.uri}")
        .setMediaItem(MediaItem.Builder().setUri(item.uri).setMediaMetadata(
          MediaMetadata.Builder().setTitle(item.title).setArtist(item.artist)
            .setAlbumTitle(item.album).setArtworkUri(item.artwork).build()).build())
        .setDurationUs(if (duration > 0) duration * 1000 else C.TIME_UNSET)
        .setIsSeekable(duration > 0)
        .build()
    }
    val state = if (playlist.isEmpty()) Player.STATE_IDLE else when (snapshot.state) {
      RemotePlaybackState.PLAYING, RemotePlaybackState.PAUSED -> Player.STATE_READY
      RemotePlaybackState.LOADING, RemotePlaybackState.BUFFERING -> Player.STATE_BUFFERING
      RemotePlaybackState.ENDED -> Player.STATE_ENDED
      else -> Player.STATE_IDLE
    }
    return State.Builder()
      .setAvailableCommands(Player.Commands.Builder().addAll(
        Player.COMMAND_PLAY_PAUSE, Player.COMMAND_STOP, Player.COMMAND_PREPARE,
        Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM, Player.COMMAND_SEEK_TO_MEDIA_ITEM,
        Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
        Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
        Player.COMMAND_GET_CURRENT_MEDIA_ITEM, Player.COMMAND_GET_TIMELINE,
        Player.COMMAND_GET_METADATA, Player.COMMAND_SET_SPEED_AND_PITCH,
      ).build())
      .setPlaylist(playlist)
      .setCurrentMediaItemIndex(if (playlist.isEmpty()) C.INDEX_UNSET else snapshot.index.coerceIn(playlist.indices))
      .setContentPositionMs(snapshot.position)
      .setPlayWhenReady(snapshot.playing, Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE)
      .setPlaybackState(state)
      .setPlaybackParameters(PlaybackParameters(snapshot.rate))
      .build()
  }

  override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
    if (playWhenReady) remote.play() else remote.pause()
    return Futures.immediateVoidFuture()
  }
  override fun handleStop(): ListenableFuture<*> { remote.stop(); return Futures.immediateVoidFuture() }
  override fun handlePrepare(): ListenableFuture<*> = Futures.immediateVoidFuture()
  override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
    when (seekCommand) {
      Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> remote.queueNext()
      Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> remote.queuePrev()
      else -> {
        if (mediaItemIndex != remote.currentTrackIndex.value) remote.skipToQueueIndex(mediaItemIndex)
        remote.seekTo(if (positionMs == C.TIME_UNSET) 0 else positionMs)
      }
    }
    return Futures.immediateVoidFuture()
  }
  override fun handleSetPlaybackParameters(playbackParameters: PlaybackParameters): ListenableFuture<*> {
    remote.setPlaybackRate(playbackParameters.speed)
    return Futures.immediateVoidFuture()
  }
  override fun handleRelease(): ListenableFuture<*> { released = true; return Futures.immediateVoidFuture() }
}
