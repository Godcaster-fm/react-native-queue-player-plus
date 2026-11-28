"use strict";

import React from 'react';
import { getHostComponent } from 'react-native-nitro-modules';
import { getTrackPlayer } from "./clients.js";
import { useActiveTrack } from "./hooks/useActiveTrack.js";
import { jsx as _jsx } from "react/jsx-runtime";
const NativeVideo = getHostComponent('QueueVideoView', () => require('react-native-queue-player/nitrogen/generated/shared/json/QueueVideoViewConfig.json'));
/** Displays the active queue track's video, or nothing for audio/empty queues.
 * Give the view a size using style. Playback is controlled by getTrackPlayer().
 */
export function Video(props) {
  const {
    track
  } = useActiveTrack();
  if (track?.isVideo !== true) return null;
  return /*#__PURE__*/_jsx(NativeVideo, {
    ...props,
    player: getTrackPlayer()
  });
}
//# sourceMappingURL=Video.js.map