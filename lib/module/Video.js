"use strict";

import React, { useCallback, useEffect, useRef, useState } from 'react';
import { Pressable, StyleSheet, View } from 'react-native';
import { getHostComponent } from 'react-native-nitro-modules';
import { getTrackPlayer } from "./clients.js";
import { useActiveTrack } from "./hooks/useActiveTrack.js";
import { useCanSkip } from "./hooks/useCanSkip.js";
import { usePlaybackState } from "./hooks/usePlaybackState.js";
import { VideoScrubber } from "./VideoScrubber.js";
import { VideoControlIcon } from "./VideoControlIcon.js";
import { jsx as _jsx, jsxs as _jsxs } from "react/jsx-runtime";
const NativeVideo = getHostComponent('QueueVideoView', () => require('react-native-queue-player/nitrogen/generated/shared/json/QueueVideoViewConfig.json'));
function VideoControls({
  onControlError,
  onInteractionChange,
  onActivity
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
    onActivity();
    try {
      await action();
      return true;
    } catch (error) {
      if (onControlError) onControlError(error);else console.warn('Video control failed', error);
      return false;
    }
  };
  const jump = forward => {
    // Read at press time as options and position may change between renders.
    const current = player.getRemoteControls();
    const {
      position,
      duration
    } = player.getProgress();
    const target = Math.max(0, position + (forward ? current.forwardJumpInterval : -current.backwardJumpInterval));
    return player.seekTo(duration > 0 ? Math.min(duration, target) : target);
  };
  const interval = options.skipMode === 'interval';
  const playing = state === 'playing' || state === 'buffering';
  const button = (icon, label, action, disabled = false, seconds) => /*#__PURE__*/_jsx(Pressable, {
    accessibilityRole: "button",
    accessibilityLabel: label,
    accessibilityState: {
      disabled
    },
    disabled: disabled,
    onPressIn: () => onInteractionChange(true),
    onPressOut: () => onInteractionChange(false),
    onPress: () => {
      void run(action);
    },
    style: ({
      pressed
    }) => [styles.button, (disabled || pressed) && styles.dimmed],
    children: /*#__PURE__*/_jsx(VideoControlIcon, {
      name: icon,
      seconds: seconds
    })
  });
  return /*#__PURE__*/_jsxs(View, {
    style: styles.controls,
    children: [/*#__PURE__*/_jsx(VideoScrubber, {
      onInteractionChange: onInteractionChange,
      onSeek: seconds => run(() => player.seekTo(seconds))
    }), /*#__PURE__*/_jsxs(View, {
      style: styles.transport,
      children: [button('previous', 'Previous', () => player.skipToPrevious(), !canSkipPrevious), interval && button('back', `Back ${options.backwardJumpInterval}s`, () => jump(false), false, options.backwardJumpInterval), button(playing ? 'pause' : 'play', playing ? 'Pause' : 'Play', () => player.getState() === 'playing' || player.getState() === 'buffering' ? player.pause() : player.play()), interval && button('forward', `Forward ${options.forwardJumpInterval}s`, () => jump(true), false, options.forwardJumpInterval), button('next', 'Next', () => player.skipToNext(), !canSkipNext)]
    })]
  });
}

/** Keep visibility separate from the native picture so hiding never detaches video. */
function VideoControlsOverlay({
  onControlError
}) {
  const [visible, setVisible] = useState(true);
  const timer = useRef(undefined);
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
  const onInteractionChange = useCallback(active => {
    interacting.current = active;
    showControls();
  }, [showControls]);
  useEffect(() => {
    showControls();
    return clearTimer;
  }, [showControls, clearTimer]);
  return /*#__PURE__*/_jsxs(View, {
    pointerEvents: "box-none",
    style: StyleSheet.absoluteFill,
    children: [/*#__PURE__*/_jsx(Pressable, {
      style: StyleSheet.absoluteFill,
      accessibilityRole: "button",
      accessibilityLabel: "Show video controls",
      onPress: showControls
    }), visible && /*#__PURE__*/_jsx(VideoControls, {
      onControlError: onControlError,
      onInteractionChange: onInteractionChange,
      onActivity: showControls
    })]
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
    track,
    index
  } = useActiveTrack();
  if (track?.isVideo !== true) return null;
  return /*#__PURE__*/_jsxs(View, {
    ...props,
    style: [styles.container, style],
    children: [/*#__PURE__*/_jsx(NativeVideo, {
      style: StyleSheet.absoluteFill,
      player: getTrackPlayer()
    }), controls && /*#__PURE__*/_jsx(VideoControlsOverlay, {
      onControlError: onControlError
    }, `${index}:${track.url}`), children]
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
    backgroundColor: 'rgba(0, 0, 0, 0.65)'
  },
  transport: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    justifyContent: 'space-evenly',
    alignItems: 'center'
  },
  button: {
    minHeight: 48,
    minWidth: 48,
    padding: 10,
    justifyContent: 'center',
    alignItems: 'center'
  },
  dimmed: {
    opacity: 0.4
  }
});
//# sourceMappingURL=Video.js.map