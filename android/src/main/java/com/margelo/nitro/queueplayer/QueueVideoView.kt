package com.margelo.nitro.queueplayer

import android.graphics.Color
import android.view.TextureView
import android.view.View
import android.widget.FrameLayout
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.facebook.react.uimanager.ThemedReactContext
import java.lang.ref.WeakReference

@UnstableApi
class QueueVideoView(context: ThemedReactContext) : HybridQueueVideoViewSpec() {
  private val surface = QueueVideoSurface(context)
  override val view: View get() = surface
  override fun onDropView() { player = null }

  override var player: HybridTrackPlayerSpec? = null
    set(value) {
      field = value
      surface.owner = value as? TrackPlayer
    }
}

/** A texture surface keeps clipping and transforms compatible with React Native. */
@UnstableApi
internal class QueueVideoSurface(context: ThemedReactContext) : FrameLayout(context), Player.Listener {
  private val texture = TextureView(context)
  private var output: ExoPlayer? = null
  private var dispose: (() -> Unit)? = null
  var owner: TrackPlayer? = null
    set(value) {
      field = value
      reconnect()
    }

  init {
    setBackgroundColor(Color.BLACK)
    addView(texture, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
  }

  override fun onAttachedToWindow() {
    super.onAttachedToWindow()
    reconnect()
  }

  override fun onDetachedFromWindow() {
    dispose?.invoke()
    dispose = null
    bind(null)
    super.onDetachedFromWindow()
  }

  private fun reconnect() {
    dispose?.invoke()
    dispose = null
    bind(null)
    val owner = owner ?: return
    if (!isAttachedToWindow) return
    val weakView = WeakReference(this)
    val id = owner.videoOutputListeners.add { weakView.get()?.bind(it) }
    dispose = { owner.videoOutputListeners.remove(id) }
    owner.refreshVideoOutput()
  }

  private fun bind(player: ExoPlayer?) {
    if (output === player) return
    output?.removeListener(this)
    output?.clearVideoTextureView(texture)
    output = player
    texture.visibility = if (player == null) View.INVISIBLE else View.VISIBLE
    player?.addListener(this)
    player?.setVideoTextureView(texture)
    updateKeepScreenOn()
    requestLayout()
  }

  /**
   * Holds FLAG_KEEP_SCREEN_ON only while this view is attached and visible
   * (Android drops it automatically otherwise) and the bound player is playing
   * or buffering toward playback. Paused, ended or idle lets the screen sleep.
   */
  private fun updateKeepScreenOn() {
    val player = output
    keepScreenOn = player != null && player.playWhenReady &&
      (player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_BUFFERING)
  }

  override fun onEvents(player: Player, events: Player.Events) {
    if (events.containsAny(Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_PLAYBACK_STATE_CHANGED)) {
      updateKeepScreenOn()
    }
  }

  override fun onVideoSizeChanged(videoSize: VideoSize) { requestLayout() }

  override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
    val size = output?.videoSize
    val aspect = if (size != null && size.height > 0) {
      size.width * size.pixelWidthHeightRatio / size.height
    } else 0f
    val width = right - left
    val height = bottom - top
    var w = width
    var h = height
    if (aspect > 0 && width > 0 && height > 0) {
      if (width.toFloat() / height > aspect) w = (height * aspect).toInt()
      else h = (width / aspect).toInt()
    }
    texture.layout((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2)
  }
}
