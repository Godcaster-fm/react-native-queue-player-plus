"use strict";

import React, { useEffect, useState } from 'react';
import { Pressable, StyleSheet, Text, View } from 'react-native';
import { getHostComponent } from 'react-native-nitro-modules';
import { getTrackPlayer } from "./clients.js";
import { useActiveTrack } from "./hooks/useActiveTrack.js";
import { useCanSkip } from "./hooks/useCanSkip.js";
import { usePlaybackState } from "./hooks/usePlaybackState.js";
import { jsx as _jsx, jsxs as _jsxs } from "react/jsx-runtime";
const NativeVideo = getHostComponent('QueueVideoView', () => require('react-native-queue-player/nitrogen/generated/shared/json/QueueVideoViewConfig.json'));
function VideoControls({
  onControlError
}) {
  const player = getTrackPlayer();
  const {
    state
  } = usePlaybackState();
  const {
    canSkipPrevious,
    canSkipNext
  } = useCanSkip();
  const [options, setOptions] = useState(() => player.getRemoteControls());
  useEffect(() => {
    // Remote options have a synchronous getter but no change event.
    const timer = setInterval(() => {
      const next = player.getRemoteControls();
      setOptions(previous => previous.skipMode === next.skipMode && previous.forwardJumpInterval === next.forwardJumpInterval && previous.backwardJumpInterval === next.backwardJumpInterval ? previous : next);
    }, 500);
    return () => clearInterval(timer);
  }, [player]);
  const run = async action => {
    try {
      await action();
    } catch (error) {
      if (onControlError) onControlError(error);else console.warn('Video control failed', error);
    }
  };
  const skip = forward => {
    // Read at press time as options and position may change between renders.
    const current = player.getRemoteControls();
    if (current.skipMode === 'track') {
      return forward ? player.skipToNext() : player.skipToPrevious();
    }
    const {
      position,
      duration
    } = player.getProgress();
    const target = Math.max(0, position + (forward ? current.forwardJumpInterval : -current.backwardJumpInterval));
    return player.seekTo(duration > 0 ? Math.min(duration, target) : target);
  };
  const interval = options.skipMode === 'interval';
  const playing = state === 'playing' || state === 'buffering';
  const button = (label, action, disabled = false) => /*#__PURE__*/_jsx(Pressable, {
    accessibilityRole: "button",
    accessibilityLabel: label,
    accessibilityState: {
      disabled
    },
    disabled: disabled,
    onPress: () => {
      void run(action);
    },
    style: ({
      pressed
    }) => [styles.button, (disabled || pressed) && styles.dimmed],
    children: /*#__PURE__*/_jsx(Text, {
      style: styles.label,
      children: label
    })
  });
  return /*#__PURE__*/_jsxs(View, {
    style: styles.controls,
    children: [button(interval ? `Back ${options.backwardJumpInterval}s` : 'Previous', () => skip(false), !interval && !canSkipPrevious), button(playing ? 'Pause' : 'Play', () => player.getState() === 'playing' || player.getState() === 'buffering' ? player.pause() : player.play()), button(interval ? `Forward ${options.forwardJumpInterval}s` : 'Next', () => skip(true), !interval && !canSkipNext)]
  });
}

/** Displays the active queue track's video with shared-player transport controls.
 * Give the view a size using style. Renders nothing for audio/empty queues.
 */
export function Video({
  controls = true,
  onControlError,
  style,
  children,
  ...props
}) {
  const {
    track
  } = useActiveTrack();
  if (track?.isVideo !== true) return null;
  return /*#__PURE__*/_jsxs(View, {
    ...props,
    style: [styles.container, style],
    children: [/*#__PURE__*/_jsx(NativeVideo, {
      style: StyleSheet.absoluteFill,
      player: getTrackPlayer()
    }), children, controls && /*#__PURE__*/_jsx(VideoControls, {
      onControlError: onControlError
    })]
  });
}
const styles = StyleSheet.create({
  container: {
    backgroundColor: 'black',
    overflow: 'hidden'
  },
  controls: {
    position: 'absolute',
    bottom: 0,
    left: 0,
    right: 0,
    flexDirection: 'row',
    justifyContent: 'space-evenly',
    alignItems: 'center',
    backgroundColor: 'rgba(0, 0, 0, 0.65)'
  },
  button: {
    minHeight: 48,
    minWidth: 48,
    padding: 12,
    justifyContent: 'center'
  },
  label: {
    color: 'white',
    fontSize: 14
  },
  dimmed: {
    opacity: 0.4
  }
});
//# sourceMappingURL=Video.js.map