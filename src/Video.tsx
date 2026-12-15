import React, { useCallback, useEffect, useRef, useState } from 'react';
import { Modal, Pressable, StatusBar, StyleSheet, View, type ViewProps } from 'react-native';
import { SafeAreaProvider, SafeAreaView } from 'react-native-safe-area-context';
import { getHostComponent } from 'react-native-nitro-modules';
import { getTrackPlayer } from './clients';
import { useActiveTrack } from './hooks/useActiveTrack';
import { useCanSkip } from './hooks/useCanSkip';
import { usePlaybackState } from './hooks/usePlaybackState';
import { VideoScrubber } from './VideoScrubber';
import { VideoControlIcon, type VideoControlIconName } from './VideoControlIcon';
import type { QueueVideoViewProps } from './QueueVideoView.nitro';

const NativeVideo = getHostComponent<QueueVideoViewProps, {}>(
  'QueueVideoView',
  () => require('react-native-queue-player/nitrogen/generated/shared/json/QueueVideoViewConfig.json')
);

export interface VideoProps extends ViewProps {
  /** Show transport, scrubber, and fullscreen controls. Default true. */
  controls?: boolean;
  /** Receives rejected transport actions. Defaults to logging a warning. */
  onControlError?: (error: unknown) => void;
}

type FullscreenControlsProps = {
  fullscreen: boolean;
  onToggleFullscreen: () => void;
};

function VideoControls({ onControlError, onInteractionChange, onActivity, fullscreen, onToggleFullscreen }: Pick<VideoProps, 'onControlError'> & FullscreenControlsProps & {
  onInteractionChange: (active: boolean) => void;
  onActivity: () => void;
}) {
  const player = getTrackPlayer();
  const { state } = usePlaybackState();
  const { canSkipPrevious, canSkipNext } = useCanSkip();
  const [options, setOptions] = useState(() => player.getRemoteControls());

  useEffect(() => {
    // Remote options have a synchronous getter but no change event.
    const timer = setInterval(() => {
      const next = player.getRemoteControls();
      setOptions(previous =>
        previous.skipMode === next.skipMode &&
        previous.forwardJumpInterval === next.forwardJumpInterval &&
        previous.backwardJumpInterval === next.backwardJumpInterval
          ? previous : next
      );
    }, 500);
    return () => clearInterval(timer);
  }, [player]);

  const run = async (action: () => Promise<void>) => {
    onActivity();
    try {
      await action();
      return true;
    } catch (error) {
      if (onControlError) onControlError(error);
      else console.warn('Video control failed', error);
      return false;
    }
  };
  const jump = (forward: boolean) => {
    // Read at press time as options and position may change between renders.
    const current = player.getRemoteControls();
    const { position, duration } = player.getProgress();
    const target = Math.max(0, position + (forward
      ? current.forwardJumpInterval : -current.backwardJumpInterval));
    return player.seekTo(duration > 0 ? Math.min(duration, target) : target);
  };
  const interval = options.skipMode === 'interval';
  const playing = state === 'playing' || state === 'buffering';
  const button = (icon: VideoControlIconName, label: string, action: () => Promise<void>, disabled = false, seconds?: number) => (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={label}
      accessibilityState={{ disabled }}
      disabled={disabled}
      onPressIn={() => onInteractionChange(true)}
      onPressOut={() => onInteractionChange(false)}
      onPress={() => { void run(action); }}
      style={({ pressed }) => [styles.button, (disabled || pressed) && styles.dimmed]}
    >
      <VideoControlIcon name={icon} seconds={seconds} />
    </Pressable>
  );

  return (
    <View style={styles.controls}>
      <VideoScrubber onInteractionChange={onInteractionChange} onSeek={seconds => run(() => player.seekTo(seconds))} />
      <View style={styles.transport}>
      {button('previous', 'Previous', () => player.skipToPrevious(), !canSkipPrevious)}
      {interval && button('back', `Back ${options.backwardJumpInterval}s`, () => jump(false), false, options.backwardJumpInterval)}
      {button(playing ? 'pause' : 'play', playing ? 'Pause' : 'Play', () =>
        player.getState() === 'playing' || player.getState() === 'buffering'
          ? player.pause() : player.play())}
      {interval && button('forward', `Forward ${options.forwardJumpInterval}s`, () => jump(true), false, options.forwardJumpInterval)}
      {button('next', 'Next', () => player.skipToNext(), !canSkipNext)}
      {button(fullscreen ? 'fullscreen-exit' : 'fullscreen', fullscreen ? 'Exit fullscreen' : 'Enter fullscreen', async () => onToggleFullscreen())}
      </View>
    </View>
  );
}

/** Keep visibility separate from the native picture so hiding never detaches video. */
function VideoControlsOverlay({ onControlError, fullscreen, onToggleFullscreen }: Pick<VideoProps, 'onControlError'> & FullscreenControlsProps) {
  const [visible, setVisible] = useState(true);
  const size = useRef({ width: 0, height: 0 });
  const timer = useRef<ReturnType<typeof setTimeout> | undefined>(undefined);
  const interacting = useRef(false);
  const clearTimer = useCallback(() => {
    if (timer.current !== undefined) clearTimeout(timer.current);
    timer.current = undefined;
  }, []);
  const showControls = useCallback(() => {
    clearTimer();
    setVisible(true);
    if (!interacting.current) {
      timer.current = setTimeout(() => setVisible(false), 3000);
    }
  }, [clearTimer]);
  const hideControls = useCallback(() => {
    clearTimer();
    setVisible(false);
  }, [clearTimer]);
  const onInteractionChange = useCallback((active: boolean) => {
    interacting.current = active;
    showControls();
  }, [showControls]);

  useEffect(() => {
    showControls();
    return clearTimer;
  }, [showControls, clearTimer]);

  return (
    <View pointerEvents="box-none" style={StyleSheet.absoluteFill}
      onLayout={({ nativeEvent: { layout } }) => {
        if (layout.width <= 0 || layout.height <= 0) return;
        if (size.current.width !== layout.width || size.current.height !== layout.height) {
          size.current = { width: layout.width, height: layout.height };
          showControls();
        }
      }}>
      <Pressable
        style={StyleSheet.absoluteFill}
        accessibilityRole="button"
        accessibilityLabel={visible ? 'Hide video controls' : 'Show video controls'}
        onPress={visible ? hideControls : showControls}
      />
      {visible && <VideoControls onControlError={onControlError}
        fullscreen={fullscreen} onToggleFullscreen={onToggleFullscreen}
        onInteractionChange={onInteractionChange} onActivity={showControls} />}
    </View>
  );
}

/** Displays the active queue track's video with shared-player transport controls.
 * Give the view a size using style. Renders nothing for audio/empty queues.
 */
export function Video({ controls = true, onControlError, style, children, ...props }: VideoProps) {
  const { track, index } = useActiveTrack();
  const [fullscreen, setFullscreen] = useState(false);
  useEffect(() => {
    if (track?.isVideo !== true || !controls) setFullscreen(false);
  }, [track?.isVideo, controls]);
  if (track?.isVideo !== true) return null;
  const content = (
    <>
      <NativeVideo style={StyleSheet.absoluteFill} player={getTrackPlayer()} />
      {controls && <VideoControlsOverlay key={`${index}:${track.url}`} onControlError={onControlError}
        fullscreen={fullscreen} onToggleFullscreen={() => setFullscreen(value => !value)} />}
      {children}
    </>
  );
  return (
    <View {...props} style={[styles.container, style]}>
      {fullscreen ? (
        <Modal visible presentationStyle="fullScreen" animationType="none"
          supportedOrientations={['portrait', 'landscape']}
          onRequestClose={() => setFullscreen(false)}>
          <StatusBar hidden />
          {/* A modal has its own window, so measure its system insets here. */}
          <SafeAreaProvider style={styles.fullscreen}>
            <SafeAreaView style={styles.fullscreen}>
              <View style={styles.fullscreen}>{content}</View>
            </SafeAreaView>
          </SafeAreaProvider>
        </Modal>
      ) : content}
    </View>
  );
}

const styles = StyleSheet.create({
  container: { backgroundColor: 'black', overflow: 'hidden' },
  fullscreen: { flex: 1, backgroundColor: 'black' },
  controls: {
    position: 'absolute', bottom: 0, left: 0, right: 0,
    backgroundColor: 'rgba(0, 0, 0, 0.65)',
  },
  transport: {
    flexDirection: 'row', alignItems: 'center',
  },
  // Equal flexible slots refit on every layout, without wrapping into a clipped
  // second row in short players. Keep vertical touch targets at least 48 points.
  button: {
    flex: 1, minWidth: 0, minHeight: 48, paddingVertical: 10,
    justifyContent: 'center', alignItems: 'center',
  },
  dimmed: { opacity: 0.4 },
});
