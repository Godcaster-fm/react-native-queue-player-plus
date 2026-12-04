"use strict";

import React, { useCallback, useEffect, useRef, useState } from 'react';
import { Modal, Pressable, StatusBar, StyleSheet, View } from 'react-native';
import { SafeAreaProvider, SafeAreaView } from 'react-native-safe-area-context';
import { getHostComponent } from 'react-native-nitro-modules';
import { getTrackPlayer } from "./clients.js";
import { useActiveTrack } from "./hooks/useActiveTrack.js";
import { useCanSkip } from "./hooks/useCanSkip.js";
import { usePlaybackState } from "./hooks/usePlaybackState.js";
import { VideoScrubber } from "./VideoScrubber.js";
import { VideoControlIcon } from "./VideoControlIcon.js";
import { jsx as _jsx, jsxs as _jsxs, Fragment as _Fragment } from "react/jsx-runtime";
const NativeVideo = getHostComponent('QueueVideoView', () => require('react-native-queue-player/nitrogen/generated/shared/json/QueueVideoViewConfig.json'));
function VideoControls({
  onControlError,
  onInteractionChange,
  onActivity,
  fullscreen,
  onToggleFullscreen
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
      children: [button('previous', 'Previous', () => player.skipToPrevious(), !canSkipPrevious), interval && button('back', `Back ${options.backwardJumpInterval}s`, () => jump(false), false, options.backwardJumpInterval), button(playing ? 'pause' : 'play', playing ? 'Pause' : 'Play', () => player.getState() === 'playing' || player.getState() === 'buffering' ? player.pause() : player.play()), interval && button('forward', `Forward ${options.forwardJumpInterval}s`, () => jump(true), false, options.forwardJumpInterval), button('next', 'Next', () => player.skipToNext(), !canSkipNext), button(fullscreen ? 'fullscreen-exit' : 'fullscreen', fullscreen ? 'Exit fullscreen' : 'Enter fullscreen', async () => onToggleFullscreen())]
    })]
  });
}

/** Keep visibility separate from the native picture so hiding never detaches video. */
function VideoControlsOverlay({
  onControlError,
  fullscreen,
  onToggleFullscreen
}) {
  const [visible, setVisible] = useState(true);
  const size = useRef({
    width: 0,
    height: 0
  });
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
    onLayout: ({
      nativeEvent: {
        layout
      }
    }) => {
      if (layout.width <= 0 || layout.height <= 0) return;
      if (size.current.width !== layout.width || size.current.height !== layout.height) {
        size.current = {
          width: layout.width,
          height: layout.height
        };
        showControls();
      }
    },
    children: [/*#__PURE__*/_jsx(Pressable, {
      style: StyleSheet.absoluteFill,
      accessibilityRole: "button",
      accessibilityLabel: "Show video controls",
      onPress: showControls
    }), visible && /*#__PURE__*/_jsx(VideoControls, {
      onControlError: onControlError,
      fullscreen: fullscreen,
      onToggleFullscreen: onToggleFullscreen,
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
  const [fullscreen, setFullscreen] = useState(false);
  useEffect(() => {
    if (track?.isVideo !== true || !controls) setFullscreen(false);
  }, [track?.isVideo, controls]);
  if (track?.isVideo !== true) return null;
  const content = /*#__PURE__*/_jsxs(_Fragment, {
    children: [/*#__PURE__*/_jsx(NativeVideo, {
      style: StyleSheet.absoluteFill,
      player: getTrackPlayer()
    }), controls && /*#__PURE__*/_jsx(VideoControlsOverlay, {
      onControlError: onControlError,
      fullscreen: fullscreen,
      onToggleFullscreen: () => setFullscreen(value => !value)
    }, `${index}:${track.url}`), children]
  });
  return /*#__PURE__*/_jsx(View, {
    ...props,
    style: [styles.container, style],
    children: fullscreen ? /*#__PURE__*/_jsxs(Modal, {
      visible: true,
      presentationStyle: "fullScreen",
      animationType: "none",
      supportedOrientations: ['portrait', 'landscape'],
      onRequestClose: () => setFullscreen(false),
      children: [/*#__PURE__*/_jsx(StatusBar, {
        hidden: true
      }), /*#__PURE__*/_jsx(SafeAreaProvider, {
        style: styles.fullscreen,
        children: /*#__PURE__*/_jsx(SafeAreaView, {
          style: styles.fullscreen,
          children: /*#__PURE__*/_jsx(View, {
            style: styles.fullscreen,
            children: content
          })
        })
      })]
    }) : content
  });
}
const styles = StyleSheet.create({
  container: {
    backgroundColor: 'black',
    overflow: 'hidden'
  },
  fullscreen: {
    flex: 1,
    backgroundColor: 'black'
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
    alignItems: 'center'
  },
  // Equal flexible slots refit on every layout, without wrapping into a clipped
  // second row in short players. Keep vertical touch targets at least 48 points.
  button: {
    flex: 1,
    minWidth: 0,
    minHeight: 48,
    paddingVertical: 10,
    justifyContent: 'center',
    alignItems: 'center'
  },
  dimmed: {
    opacity: 0.4
  }
});
//# sourceMappingURL=Video.js.map