import React, { useEffect, useState } from 'react';
import { Pressable, StyleSheet, View, type ViewProps } from 'react-native';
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
  /** Show track navigation, play/pause, and configured interval controls. Default true. */
  controls?: boolean;
  /** Receives rejected transport actions. Defaults to logging a warning. */
  onControlError?: (error: unknown) => void;
}

function VideoControls({ onControlError }: Pick<VideoProps, 'onControlError'>) {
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
    try {
      await action();
    } catch (error) {
      if (onControlError) onControlError(error);
      else console.warn('Video control failed', error);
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
      onPress={() => { void run(action); }}
      style={({ pressed }) => [styles.button, (disabled || pressed) && styles.dimmed]}
    >
      <VideoControlIcon name={icon} seconds={seconds} />
    </Pressable>
  );

  return (
    <View style={styles.controls}>
      <VideoScrubber onSeek={seconds => { void run(() => player.seekTo(seconds)); }} />
      <View style={styles.transport}>
      {button('previous', 'Previous', () => player.skipToPrevious(), !canSkipPrevious)}
      {interval && button('back', `Back ${options.backwardJumpInterval}s`, () => jump(false), false, options.backwardJumpInterval)}
      {button(playing ? 'pause' : 'play', playing ? 'Pause' : 'Play', () =>
        player.getState() === 'playing' || player.getState() === 'buffering'
          ? player.pause() : player.play())}
      {interval && button('forward', `Forward ${options.forwardJumpInterval}s`, () => jump(true), false, options.forwardJumpInterval)}
      {button('next', 'Next', () => player.skipToNext(), !canSkipNext)}
      </View>
    </View>
  );
}

/** Displays the active queue track's video with shared-player transport controls.
 * Give the view a size using style. Renders nothing for audio/empty queues.
 */
export function Video({ controls = true, onControlError, style, children, ...props }: VideoProps) {
  const { track, index } = useActiveTrack();
  if (track?.isVideo !== true) return null;
  return (
    <View {...props} style={[styles.container, style]}>
      <NativeVideo style={StyleSheet.absoluteFill} player={getTrackPlayer()} />
      {children}
      {controls && <VideoControls key={`${index}:${track.url}`} onControlError={onControlError} />}
    </View>
  );
}

const styles = StyleSheet.create({
  container: { backgroundColor: 'black', overflow: 'hidden' },
  controls: {
    position: 'absolute', bottom: 0, left: 0, right: 0,
    backgroundColor: 'rgba(0, 0, 0, 0.65)',
  },
  transport: {
    flexDirection: 'row', flexWrap: 'wrap', justifyContent: 'space-evenly', alignItems: 'center',
  },
  button: { minHeight: 48, minWidth: 48, padding: 10, justifyContent: 'center', alignItems: 'center' },
  dimmed: { opacity: 0.4 },
});
