import React from 'react';
import type { ViewProps } from 'react-native';
import { getHostComponent } from 'react-native-nitro-modules';
import { getTrackPlayer } from './clients';
import { useActiveTrack } from './hooks/useActiveTrack';
import type { QueueVideoViewProps } from './QueueVideoView.nitro';

const NativeVideo = getHostComponent<QueueVideoViewProps, {}>(
  'QueueVideoView',
  () => require('react-native-queue-player/nitrogen/generated/shared/json/QueueVideoViewConfig.json')
);

export type VideoProps = ViewProps;

/** Displays the active queue track's video, or nothing for audio/empty queues.
 * Give the view a size using style. Playback is controlled by getTrackPlayer().
 */
export function Video(props: VideoProps) {
  const { track } = useActiveTrack();
  if (track?.isVideo !== true) return null;
  return <NativeVideo {...props} player={getTrackPlayer()} />;
}
