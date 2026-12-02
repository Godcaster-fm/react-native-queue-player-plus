import React, { useEffect, useState } from 'react';
import { Pressable, StyleSheet, Text, View, type ViewProps } from 'react-native';
import { getHostComponent } from 'react-native-nitro-modules';
import { getTrackPlayer } from './clients';
import { useActiveTrack } from './hooks/useActiveTrack';
import { useCanSkip } from './hooks/useCanSkip';
import { usePlaybackState } from './hooks/usePlaybackState';
import type { QueueVideoViewProps } from './QueueVideoView.nitro';

const NativeVideo = getHostComponent<QueueVideoViewProps, {}>(
  'QueueVideoView',
  () => require('react-native-queue-player/nitrogen/generated/shared/json/QueueVideoViewConfig.json')
);

export interface VideoProps extends ViewProps {
  /** Show transport controls matching the player's remote controls. Default true. */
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
  const skip = (forward: boolean) => {
    // Read at press time as options and position may change between renders.
    const current = player.getRemoteControls();
    if (current.skipMode === 'track') {
      return forward ? player.skipToNext() : player.skipToPrevious();
    }
    const { position, duration } = player.getProgress();
    const target = Math.max(0, position + (forward
      ? current.forwardJumpInterval : -current.backwardJumpInterval));
    return player.seekTo(duration > 0 ? Math.min(duration, target) : target);
  };
  const interval = options.skipMode === 'interval';
  const playing = state === 'playing' || state === 'buffering';
  const button = (label: string, action: () => Promise<void>, disabled = false) => (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={label}
      accessibilityState={{ disabled }}
      disabled={disabled}
      onPress={() => { void run(action); }}
      style={({ pressed }) => [styles.button, (disabled || pressed) && styles.dimmed]}
    >
      <Text style={styles.label}>{label}</Text>
    </Pressable>
  );

  return (
    <View style={styles.controls}>
      {button(interval ? `Back ${options.backwardJumpInterval}s` : 'Previous',
        () => skip(false), !interval && !canSkipPrevious)}
      {button(playing ? 'Pause' : 'Play', () =>
        player.getState() === 'playing' || player.getState() === 'buffering'
          ? player.pause() : player.play())}
      {button(interval ? `Forward ${options.forwardJumpInterval}s` : 'Next',
        () => skip(true), !interval && !canSkipNext)}
    </View>
  );
}

/** Displays the active queue track's video with shared-player transport controls.
 * Give the view a size using style. Renders nothing for audio/empty queues.
 */
export function Video({ controls = true, onControlError, style, children, ...props }: VideoProps) {
  const { track } = useActiveTrack();
  if (track?.isVideo !== true) return null;
  return (
    <View {...props} style={[styles.container, style]}>
      <NativeVideo style={StyleSheet.absoluteFill} player={getTrackPlayer()} />
      {children}
      {controls && <VideoControls onControlError={onControlError} />}
    </View>
  );
}

const styles = StyleSheet.create({
  container: { backgroundColor: 'black', overflow: 'hidden' },
  controls: {
    position: 'absolute', bottom: 0, left: 0, right: 0,
    flexDirection: 'row', justifyContent: 'space-evenly', alignItems: 'center',
    backgroundColor: 'rgba(0, 0, 0, 0.65)',
  },
  button: { minHeight: 48, minWidth: 48, padding: 12, justifyContent: 'center' },
  label: { color: 'white', fontSize: 14 },
  dimmed: { opacity: 0.4 },
});
