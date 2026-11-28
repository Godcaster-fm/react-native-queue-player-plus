import React from 'react';
import { act, create, type ReactTestRenderer } from 'react-test-renderer';
import { afterEach, beforeEach, expect, jest, test } from '@jest/globals';
import { Video } from '../Video';
import { getTrackPlayer } from '../clients';
import type { TrackItem } from '../types';

jest.mock('../clients', () => ({ getTrackPlayer: jest.fn() }));
jest.mock('react-native-nitro-modules', () => ({
  getHostComponent: () => 'QueueVideoView',
}));

let renderer: ReactTestRenderer;
let trackListener: (track: TrackItem | undefined, index: number, reason: 'auto-advance') => void;
const disposeTrack = jest.fn();
const disposeQueue = jest.fn();
const video = { url: 'file:///movie.mp4', isVideo: true };

beforeEach(() => {
  jest.clearAllMocks();
  jest.mocked(getTrackPlayer).mockReturnValue({
    getQueue: async () => [video],
    getCurrentTrackIndex: () => 0,
    onTrackChange: (listener: typeof trackListener) => {
      trackListener = listener;
      return disposeTrack;
    },
    onQueueChange: () => disposeQueue,
  } as unknown as ReturnType<typeof getTrackPlayer>);
});

afterEach(() => { act(() => renderer?.unmount()); });

test('mounting during video playback binds the existing queue player and forwards layout props', async () => {
  await act(async () => { renderer = create(<Video testID="video" style={{ height: 240 }} />); });
  const rendered = renderer.toJSON() as any;
  expect(rendered.type).toBe('QueueVideoView');
  expect(rendered.props.player).toBe(getTrackPlayer());
  expect(rendered.props.testID).toBe('video');
  expect(rendered.props.style).toEqual({ height: 240 });
});

test('video/audio transitions and clearing the queue show or remove the native viewer', async () => {
  await act(async () => { renderer = create(<Video />); });
  for (const track of [{ url: 'audio.mp3' }, { url: 'audio.mp3', isVideo: false }, undefined]) {
    act(() => trackListener(track, track ? 0 : -1, 'auto-advance'));
    expect(renderer.toJSON()).toBeNull();
    act(() => trackListener(video, 1, 'auto-advance'));
    expect(renderer.toJSON()).not.toBeNull();
  }
});

test('unmount removes subscriptions', async () => {
  await act(async () => { renderer = create(<Video />); });
  act(() => renderer.unmount());
  expect(disposeTrack).toHaveBeenCalledTimes(1);
  expect(disposeQueue).toHaveBeenCalledTimes(1);
});
