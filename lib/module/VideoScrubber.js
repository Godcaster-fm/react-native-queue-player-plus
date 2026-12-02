"use strict";

import React, { useEffect, useRef, useState } from 'react';
import { StyleSheet, Text, View } from 'react-native';
import { getTrackPlayer } from "./clients.js";
import { jsx as _jsx, jsxs as _jsxs } from "react/jsx-runtime";
function timeLabel(seconds) {
  const total = Math.max(0, Math.floor(seconds));
  const hours = Math.floor(total / 3600);
  const minutes = Math.floor(total / 60) % 60;
  const remainder = String(total % 60).padStart(2, '0');
  return hours > 0 ? `${hours}:${String(minutes).padStart(2, '0')}:${remainder}` : `${minutes}:${remainder}`;
}
export function VideoScrubber({
  onSeek,
  onInteractionChange
}) {
  const player = getTrackPlayer();
  const [progress, setProgress] = useState(() => player.getProgress());
  const [preview, setPreview] = useState(null);
  const width = useRef(0);
  const dragging = useRef(false);
  const startIndex = useRef(-1);
  useEffect(() => {
    // Progress events only fire during playback. Polling also picks up duration
    // discovery and external seeks while paused, without changing playback.
    const timer = setInterval(() => setProgress(player.getProgress()), 500);
    return () => clearInterval(timer);
  }, [player]);
  const duration = progress.duration;
  const seekable = Number.isFinite(duration) && duration > 0;
  useEffect(() => {
    if (dragging.current) onInteractionChange(false);
    dragging.current = false;
    setPreview(null);
  }, [duration, onInteractionChange]);
  if (!seekable) return null;
  const clamp = value => Math.max(0, Math.min(duration, value));
  const position = clamp(preview ?? (Number.isFinite(progress.position) ? progress.position : 0));
  const fraction = position / duration;
  const target = event => width.current > 0 ? clamp(event.nativeEvent.locationX / width.current * duration) : null;
  const cancel = () => {
    onInteractionChange(false);
    dragging.current = false;
    setPreview(null);
  };
  const commit = seconds => {
    // Revalidate at release: a queue transition or live source must not receive
    // a seek calculated against the old track's timeline.
    const current = player.getProgress();
    if (!Number.isFinite(current.duration) || current.duration <= 0) return;
    onSeek(Math.max(0, Math.min(current.duration, seconds)));
  };
  return /*#__PURE__*/_jsxs(View, {
    style: styles.container,
    children: [/*#__PURE__*/_jsx(View, {
      accessible: true,
      accessibilityRole: "adjustable",
      accessibilityLabel: "Playback position",
      accessibilityValue: {
        min: 0,
        max: duration,
        now: position,
        text: `${timeLabel(position)} of ${timeLabel(duration)}`
      },
      accessibilityActions: [{
        name: 'increment',
        label: 'Forward 10 seconds'
      }, {
        name: 'decrement',
        label: 'Back 10 seconds'
      }],
      onAccessibilityAction: ({
        nativeEvent
      }) => {
        if (nativeEvent.actionName === 'increment' || nativeEvent.actionName === 'decrement') {
          const current = player.getProgress();
          commit(current.position + (nativeEvent.actionName === 'increment' ? 10 : -10));
        }
      },
      onLayout: ({
        nativeEvent
      }) => {
        width.current = nativeEvent.layout.width;
      },
      onStartShouldSetResponder: () => width.current > 0,
      onMoveShouldSetResponder: () => width.current > 0,
      onResponderGrant: event => {
        onInteractionChange(true);
        dragging.current = true;
        startIndex.current = player.getCurrentTrackIndex();
        setPreview(target(event));
      },
      onResponderMove: event => {
        if (dragging.current) setPreview(target(event));
      },
      onResponderRelease: event => {
        const seconds = target(event);
        if (dragging.current && seconds !== null && startIndex.current === player.getCurrentTrackIndex()) {
          commit(seconds);
        }
        cancel();
      },
      onResponderTerminationRequest: () => true,
      onResponderTerminate: cancel,
      style: styles.touchArea,
      children: /*#__PURE__*/_jsxs(View, {
        pointerEvents: "none",
        style: styles.rail,
        children: [/*#__PURE__*/_jsx(View, {
          style: [styles.fill, {
            width: `${fraction * 100}%`
          }]
        }), /*#__PURE__*/_jsx(View, {
          style: [styles.thumb, {
            left: `${fraction * 100}%`
          }]
        })]
      })
    }), /*#__PURE__*/_jsxs(View, {
      pointerEvents: "none",
      style: styles.times,
      children: [/*#__PURE__*/_jsx(Text, {
        style: styles.time,
        children: timeLabel(position)
      }), /*#__PURE__*/_jsx(Text, {
        style: styles.time,
        children: timeLabel(duration)
      })]
    })]
  });
}
const styles = StyleSheet.create({
  container: {
    paddingHorizontal: 16
  },
  touchArea: {
    height: 48,
    justifyContent: 'center'
  },
  rail: {
    height: 4,
    borderRadius: 2,
    backgroundColor: 'rgba(255,255,255,0.35)'
  },
  fill: {
    height: 4,
    borderRadius: 2,
    backgroundColor: 'white'
  },
  thumb: {
    position: 'absolute',
    top: -5,
    marginLeft: -7,
    width: 14,
    height: 14,
    borderRadius: 7,
    backgroundColor: 'white'
  },
  times: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    marginTop: -8
  },
  time: {
    color: 'white',
    fontSize: 12,
    fontVariant: ['tabular-nums']
  }
});
//# sourceMappingURL=VideoScrubber.js.map