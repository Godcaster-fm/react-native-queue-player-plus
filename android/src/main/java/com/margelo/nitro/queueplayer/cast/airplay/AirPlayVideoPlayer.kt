package com.margelo.nitro.queueplayer.cast.airplay

import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.margelo.nitro.queueplayer.cast.RemotePlaybackState

/**
 * MediaSession player for AirPlay video mode: mirrors the receiver's state
 * for the notification / lock screen and forwards their commands to the
 * [AirPlayVideoSession]. Nothing decodes or renders on the phone.
 */
@UnstableApi
internal class AirPlayVideoPlayer(
  private val session: AirPlayVideoSession,
) : SimpleBasePlayer(Looper.getMainLooper()) {

  private var released = false

  /** Main thread: re-read the session snapshot. */
  fun refresh() {
    if (!released) invalidateState()
  }

  override fun getState(): State {
    val s = session.snapshot
    val playlist = s.items.mapIndexed { index, item ->
      val durationMs = if (index == s.index && s.durationMs > 0) s.durationMs else item.durationMs ?: 0
      MediaItemData.Builder("$index:${item.uri}")
        .setMediaItem(
          MediaItem.Builder()
            .setMediaId(item.uri.toString())
            .setUri(item.uri)
            .setMediaMetadata(
              MediaMetadata.Builder()
                .setTitle(item.title)
                .setArtist(item.artist)
                .setAlbumTitle(item.album)
                .setArtworkUri(item.artwork)
                .build()
            )
            .build()
        )
        .setDurationUs(if (durationMs > 0) durationMs * 1000 else C.TIME_UNSET)
        .setIsSeekable(durationMs > 0)
        .build()
    }
    val playbackState = when {
      playlist.isEmpty() -> Player.STATE_IDLE
      else -> when (s.state) {
        RemotePlaybackState.PLAYING, RemotePlaybackState.PAUSED -> Player.STATE_READY
        RemotePlaybackState.LOADING, RemotePlaybackState.BUFFERING -> Player.STATE_BUFFERING
        RemotePlaybackState.ENDED -> Player.STATE_ENDED
        RemotePlaybackState.IDLE, RemotePlaybackState.ERROR -> Player.STATE_IDLE
      }
    }
    return State.Builder()
      .setAvailableCommands(COMMANDS)
      .setPlaylist(playlist)
      .setCurrentMediaItemIndex(if (playlist.isEmpty()) C.INDEX_UNSET else s.index.coerceIn(playlist.indices))
      .setContentPositionMs(s.positionMs)
      .setPlayWhenReady(s.playWhenReady, Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE)
      .setPlaybackState(playbackState)
      .setPlaybackParameters(PlaybackParameters(s.rate))
      .build()
  }

  override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
    if (playWhenReady) session.play() else session.pause()
    return Futures.immediateVoidFuture()
  }

  override fun handleStop(): ListenableFuture<*> {
    session.stop()
    return Futures.immediateVoidFuture()
  }

  override fun handlePrepare(): ListenableFuture<*> = Futures.immediateVoidFuture()

  override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
    when (seekCommand) {
      Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> session.queueNext()
      Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> session.queuePrev()
      Player.COMMAND_SEEK_TO_MEDIA_ITEM -> session.skipToQueueIndex(mediaItemIndex)
      else -> session.seekTo(if (positionMs == C.TIME_UNSET) 0 else positionMs)
    }
    return Futures.immediateVoidFuture()
  }

  override fun handleSetPlaybackParameters(playbackParameters: PlaybackParameters): ListenableFuture<*> {
    session.setPlaybackRate(playbackParameters.speed)
    return Futures.immediateVoidFuture()
  }

  override fun handleRelease(): ListenableFuture<*> {
    released = true
    return Futures.immediateVoidFuture()
  }

  private companion object {
    val COMMANDS: Player.Commands = Player.Commands.Builder()
      .addAll(
        Player.COMMAND_PLAY_PAUSE,
        Player.COMMAND_STOP,
        Player.COMMAND_PREPARE,
        Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
        Player.COMMAND_SEEK_TO_MEDIA_ITEM,
        Player.COMMAND_SEEK_TO_NEXT,
        Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
        Player.COMMAND_SEEK_TO_PREVIOUS,
        Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
        Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
        Player.COMMAND_GET_TIMELINE,
        Player.COMMAND_GET_METADATA,
        Player.COMMAND_SET_SPEED_AND_PITCH,
      )
      .build()
  }
}
