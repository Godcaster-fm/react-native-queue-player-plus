import React from 'react';
import { act, create, type ReactTestRenderer } from 'react-test-renderer';
import { afterEach, beforeEach, expect, jest, test } from '@jest/globals';
import { Modal, StyleSheet } from 'react-native';
import { Video } from '../Video';
import { getTrackPlayer } from '../clients';
import type { TrackItem } from '../types';

jest.mock('../clients', () => ({ getTrackPlayer: jest.fn() }));
jest.mock('react-native-safe-area-context', () =>
  require('react-native-safe-area-context/jest/mock').default);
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
    getState: jest.fn(() => 'paused'),
    onStateChange: jest.fn(() => jest.fn()),
    getCanSkipNext: () => true,
    getCanSkipPrevious: () => false,
    onSkipCapabilityChange: jest.fn(() => jest.fn()),
    getRemoteControls: jest.fn(() => ({ skipMode: 'track', forwardJumpInterval: 30, backwardJumpInterval: 10 })),
    getProgress: jest.fn(() => ({ position: 95, duration: 100, buffered: 0 })),
    play: jest.fn<() => Promise<void>>().mockResolvedValue(undefined),
    pause: jest.fn<() => Promise<void>>().mockResolvedValue(undefined),
    skipToNext: jest.fn<() => Promise<void>>().mockResolvedValue(undefined),
    skipToPrevious: jest.fn<() => Promise<void>>().mockResolvedValue(undefined),
    seekTo: jest.fn<(position: number) => Promise<void>>().mockResolvedValue(undefined),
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
  expect(renderer.root.findByType('QueueVideoView' as any).props.player).toBe(getTrackPlayer());
  expect(rendered.props.testID).toBe('video');
  expect(StyleSheet.flatten(rendered.props.style)).toMatchObject({ height: 240 });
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

const control = (label: string) => renderer.root.findAll(node => node.props.accessibilityRole === 'button' &&
    node.props.accessibilityLabel === label)[0];

test.each(['button', 'back'])('fullscreen exits via %s and preserves the queue player and inline layout', async exit => {
  await act(async () => { renderer = create(<Video style={{ height: 240 }} />); });
  await act(async () => { control('Enter fullscreen').props.onPress(); });
  expect(renderer.root.findByType(Modal).props.presentationStyle).toBe('fullScreen');
  expect(renderer.root.findAllByType('QueueVideoView' as any)).toHaveLength(1);
  expect(renderer.root.findByType('QueueVideoView' as any).props.player).toBe(getTrackPlayer());
  expect(control('Exit fullscreen')).toBeDefined();
  await act(async () => {
    if (exit === 'button') control('Exit fullscreen').props.onPress();
    else renderer.root.findByType(Modal).props.onRequestClose();
  });
  expect(renderer.root.findAllByType(Modal)).toHaveLength(0);
  expect(control('Enter fullscreen')).toBeDefined();
  expect(StyleSheet.flatten((renderer.toJSON() as any).props.style).height).toBe(240);
  expect(getTrackPlayer().play).not.toHaveBeenCalled();
  expect(getTrackPlayer().pause).not.toHaveBeenCalled();
  expect(getTrackPlayer().seekTo).not.toHaveBeenCalled();
});

test('switching to audio closes fullscreen and the next video starts inline', async () => {
  await act(async () => { renderer = create(<Video />); });
  await act(async () => { control('Enter fullscreen').props.onPress(); });
  act(() => trackListener({ url: 'audio.mp3' }, 1, 'auto-advance'));
  expect(renderer.toJSON()).toBeNull();
  act(() => trackListener(video, 2, 'auto-advance'));
  expect(renderer.root.findAllByType(Modal)).toHaveLength(0);
  expect(control('Enter fullscreen')).toBeDefined();
});

test('turning off controls exits fullscreen', async () => {
  await act(async () => { renderer = create(<Video />); });
  await act(async () => { control('Enter fullscreen').props.onPress(); });
  await act(async () => { renderer.update(<Video controls={false} />); });
  expect(renderer.root.findAllByType(Modal)).toHaveLength(0);
  expect(renderer.root.findAllByType('QueueVideoView' as any)).toHaveLength(1);
});

test('controls dispatch transport actions and respect queue boundaries', async () => {
  await act(async () => { renderer = create(<Video />); });
  expect(control('Previous').props.disabled).toBe(true);
  expect(control('Next').props.disabled).toBe(false);
  await act(async () => { control('Play').props.onPress(); control('Next').props.onPress(); });
  expect(getTrackPlayer().play).toHaveBeenCalledTimes(1);
  expect(getTrackPlayer().skipToNext).toHaveBeenCalledTimes(1);
  const listener = jest.mocked(getTrackPlayer().onStateChange).mock.calls[0][0];
  act(() => listener('playing', 'system'));
  jest.mocked(getTrackPlayer().getState).mockReturnValue('playing');
  await act(async () => { control('Pause').props.onPress(); });
  expect(getTrackPlayer().pause).toHaveBeenCalledTimes(1);
});

test('interval controls follow remote settings and seek using current progress', async () => {
  jest.useFakeTimers();
  try {
    await act(async () => { renderer = create(<Video />); });
    jest.mocked(getTrackPlayer().getRemoteControls).mockReturnValue({
      skipMode: 'interval', forwardJumpInterval: 30, backwardJumpInterval: 10,
    });
    act(() => jest.advanceTimersByTime(500));
    expect(control('Back 10s').props.disabled).toBe(false);
    await act(async () => { control('Forward 30s').props.onPress(); });
    expect(getTrackPlayer().seekTo).toHaveBeenLastCalledWith(100);
    jest.mocked(getTrackPlayer().getProgress).mockReturnValue({ position: 3, duration: 100, buffered: 0 });
    await act(async () => { control('Back 10s').props.onPress(); });
    expect(getTrackPlayer().seekTo).toHaveBeenLastCalledWith(0);
    act(() => renderer.unmount());
    jest.mocked(getTrackPlayer().getRemoteControls).mockClear();
    act(() => jest.advanceTimersByTime(1000));
    expect(getTrackPlayer().getRemoteControls).not.toHaveBeenCalled();
  } finally {
    jest.useRealTimers();
  }
});

test('controls can be hidden without subscribing to control state', async () => {
  await act(async () => { renderer = create(<Video controls={false} />); });
  expect(renderer.root.findAll(node => node.props.accessibilityRole === 'button')).toHaveLength(0);
  expect(getTrackPlayer().onStateChange).not.toHaveBeenCalled();
});

test('rejected transport actions reach onControlError', async () => {
  const error = new Error('Playback failed');
  const onControlError = jest.fn();
  jest.mocked(getTrackPlayer().play).mockRejectedValue(error);
  await act(async () => { renderer = create(<Video onControlError={onControlError} />); });
  await act(async () => { control('Play').props.onPress(); });
  expect(onControlError).toHaveBeenCalledWith(error);
});

test.each(['track', 'interval'] as const)('%s mode keeps track controls synchronized with skip capabilities', async (skipMode) => {
  jest.mocked(getTrackPlayer().getRemoteControls).mockReturnValue({
    skipMode, forwardJumpInterval: 30, backwardJumpInterval: 10,
  });
  await act(async () => { renderer = create(<Video />); });
  expect(control('Previous').props.accessibilityState.disabled).toBe(true);
  expect(control('Next').props.disabled).toBe(false);
  await act(async () => { control('Next').props.onPress(); });
  expect(getTrackPlayer().skipToNext).toHaveBeenCalledTimes(1);
  const listener = jest.mocked(getTrackPlayer().onSkipCapabilityChange).mock.calls[0][0];
  act(() => listener({ canSkipPrevious: true, canSkipNext: false }));
  expect(control('Previous').props.disabled).toBe(false);
  expect(control('Next').props.accessibilityState.disabled).toBe(true);
  await act(async () => { control('Previous').props.onPress(); });
  expect(getTrackPlayer().skipToPrevious).toHaveBeenCalledTimes(1);
  expect(getTrackPlayer().seekTo).not.toHaveBeenCalled();
  act(() => listener({ canSkipPrevious: false, canSkipNext: false }));
  expect(control('Previous').props.disabled).toBe(true);
  expect(control('Next').props.disabled).toBe(true);
  if (skipMode === 'interval') {
    expect(control('Back 10s').props.disabled).toBe(false);
    expect(control('Forward 30s').props.disabled).toBe(false);
  }
});

const scrubber = () => renderer.root.findAll(node =>
  node.props.accessibilityRole === 'adjustable')[0];
const touch = (locationX: number) => ({ nativeEvent: { locationX } });

test.each([0, -1, Infinity, NaN])('hides the scrubber for live or unknown duration %s', async duration => {
  jest.mocked(getTrackPlayer().getProgress).mockReturnValue({ position: 0, duration, buffered: 0 });
  await act(async () => { renderer = create(<Video />); });
  expect(scrubber()).toBeUndefined();
});

test('scrubbing previews time and seeks once on release, clamped to the duration', async () => {
  await act(async () => { renderer = create(<Video />); });
  expect(scrubber().props.accessibilityValue.text).toBe('1:35 of 1:40');
  act(() => scrubber().props.onLayout({ nativeEvent: { layout: { width: 200 } } }));
  act(() => scrubber().props.onResponderGrant(touch(50)));
  expect(scrubber().props.accessibilityValue.now).toBe(25);
  act(() => scrubber().props.onResponderMove(touch(100)));
  expect(scrubber().props.accessibilityValue.now).toBe(50);
  expect(getTrackPlayer().seekTo).not.toHaveBeenCalled();
  await act(async () => { scrubber().props.onResponderRelease(touch(250)); });
  expect(getTrackPlayer().seekTo).toHaveBeenCalledTimes(1);
  expect(getTrackPlayer().seekTo).toHaveBeenLastCalledWith(100);
});

test('cancelled scrubs and a source becoming live do not seek', async () => {
  await act(async () => { renderer = create(<Video />); });
  act(() => scrubber().props.onLayout({ nativeEvent: { layout: { width: 200 } } }));
  act(() => scrubber().props.onResponderGrant(touch(50)));
  act(() => scrubber().props.onResponderTerminate());
  expect(scrubber().props.accessibilityValue.now).toBe(95);
  expect(getTrackPlayer().seekTo).not.toHaveBeenCalled();
  act(() => scrubber().props.onResponderGrant(touch(50)));
  jest.mocked(getTrackPlayer().getProgress).mockReturnValue({ position: 0, duration: 0, buffered: 0 });
  await act(async () => { scrubber().props.onResponderRelease(touch(100)); });
  expect(getTrackPlayer().seekTo).not.toHaveBeenCalled();
});

test('screen readers can seek with increment and decrement actions', async () => {
  await act(async () => { renderer = create(<Video />); });
  await act(async () => { scrubber().props.onAccessibilityAction({ nativeEvent: { actionName: 'increment' } }); });
  expect(getTrackPlayer().seekTo).toHaveBeenLastCalledWith(100);
  await act(async () => { scrubber().props.onAccessibilityAction({ nativeEvent: { actionName: 'decrement' } }); });
  expect(getTrackPlayer().seekTo).toHaveBeenLastCalledWith(85);
});

test('scrubber refreshes while paused and disappears when duration becomes unknown', async () => {
  jest.useFakeTimers();
  try {
    await act(async () => { renderer = create(<Video />); });
    jest.mocked(getTrackPlayer().getProgress).mockReturnValue({ position: 20, duration: 120, buffered: 0 });
    act(() => jest.advanceTimersByTime(500));
    expect(scrubber().props.accessibilityValue.text).toBe('0:20 of 2:00');
    jest.mocked(getTrackPlayer().getProgress).mockReturnValue({ position: 0, duration: 0, buffered: 0 });
    act(() => jest.advanceTimersByTime(500));
    expect(scrubber()).toBeUndefined();
    act(() => renderer.unmount());
    jest.mocked(getTrackPlayer().getProgress).mockClear();
    act(() => jest.advanceTimersByTime(1000));
    expect(getTrackPlayer().getProgress).not.toHaveBeenCalled();
  } finally {
    jest.useRealTimers();
  }
});

test('controls auto-hide after three seconds and tapping video reveals them without changing playback', async () => {
  jest.useFakeTimers();
  try {
    await act(async () => { renderer = create(<Video />); });
    const nativeView = renderer.root.findByType('QueueVideoView' as any);
    act(() => jest.advanceTimersByTime(2999));
    expect(control('Play')).toBeDefined();
    act(() => jest.advanceTimersByTime(1));
    expect(control('Play')).toBeUndefined();
    expect(scrubber()).toBeUndefined();
    expect(renderer.root.findByType('QueueVideoView' as any)).toBe(nativeView);
    act(() => control('Show video controls').props.onPress());
    expect(control('Play')).toBeDefined();
    expect(scrubber()).toBeDefined();
    expect(getTrackPlayer().play).not.toHaveBeenCalled();
    expect(getTrackPlayer().pause).not.toHaveBeenCalled();
    act(() => jest.advanceTimersByTime(3000));
    expect(control('Play')).toBeUndefined();
  } finally {
    act(() => renderer.unmount());
    jest.useRealTimers();
  }
});

test('tapping video while controls are visible hides them before the timeout', async () => {
  jest.useFakeTimers();
  try {
    await act(async () => { renderer = create(<Video />); });
    act(() => jest.advanceTimersByTime(1000));
    act(() => control('Hide video controls').props.onPress());
    expect(control('Play')).toBeUndefined();
    expect(scrubber()).toBeUndefined();
    act(() => control('Show video controls').props.onPress());
    expect(control('Play')).toBeDefined();
    act(() => control('Hide video controls').props.onPress());
    expect(control('Play')).toBeUndefined();
    // A cancelled timer must not fire later and fight a subsequent show.
    act(() => control('Show video controls').props.onPress());
    act(() => jest.advanceTimersByTime(2999));
    expect(control('Play')).toBeDefined();
    expect(getTrackPlayer().play).not.toHaveBeenCalled();
    expect(getTrackPlayer().pause).not.toHaveBeenCalled();
  } finally {
    act(() => renderer.unmount());
    jest.useRealTimers();
  }
});

test('using transport controls resets the inactivity timer', async () => {
  jest.useFakeTimers();
  try {
    await act(async () => { renderer = create(<Video />); });
    act(() => jest.advanceTimersByTime(2500));
    await act(async () => { control('Play').props.onPress(); });
    act(() => jest.advanceTimersByTime(2500));
    expect(control('Play')).toBeDefined();
    act(() => jest.advanceTimersByTime(500));
    expect(control('Play')).toBeUndefined();
  } finally {
    act(() => renderer.unmount());
    jest.useRealTimers();
  }
});

test('resizing reveals controls without remounting the video or keeping controls permanently visible', async () => {
  jest.useFakeTimers();
  try {
    await act(async () => { renderer = create(<Video />); });
    const nativeView = renderer.root.findByType('QueueVideoView' as any);
    const overlay = () => renderer.root.findAll(node =>
      node.props.pointerEvents === 'box-none' && node.props.onLayout)[0];
    const resize = (width: number, height: number) => act(() => {
      overlay().props.onLayout({ nativeEvent: { layout: { width, height } } });
    });
    resize(640, 360);
    act(() => jest.advanceTimersByTime(3000));
    expect(control('Play')).toBeUndefined();
    resize(240, 135);
    expect(control('Play')).toBeDefined();
    expect(control('Enter fullscreen')).toBeDefined();
    expect(renderer.root.findByType('QueueVideoView' as any)).toBe(nativeView);
    act(() => jest.advanceTimersByTime(2500));
    resize(240, 135);
    act(() => jest.advanceTimersByTime(500));
    expect(control('Play')).toBeUndefined();
    resize(240, 200);
    expect(control('Play')).toBeDefined();
    expect(getTrackPlayer().play).not.toHaveBeenCalled();
    expect(getTrackPlayer().pause).not.toHaveBeenCalled();
  } finally {
    act(() => renderer.unmount());
    jest.useRealTimers();
  }
});

test.each(['onResponderRelease', 'onResponderTerminate'])('scrubbing keeps controls visible until %s', async endGesture => {
  jest.useFakeTimers();
  try {
    await act(async () => { renderer = create(<Video />); });
    act(() => scrubber().props.onLayout({ nativeEvent: { layout: { width: 200 } } }));
    act(() => scrubber().props.onResponderGrant(touch(50)));
    act(() => jest.advanceTimersByTime(6000));
    expect(scrubber()).toBeDefined();
    expect(control('Play')).toBeDefined();
    await act(async () => { scrubber().props[endGesture](touch(100)); });
    act(() => jest.advanceTimersByTime(2999));
    expect(control('Play')).toBeDefined();
    act(() => jest.advanceTimersByTime(1));
    expect(control('Play')).toBeUndefined();
  } finally {
    act(() => renderer.unmount());
    jest.useRealTimers();
  }
});

test('changing videos restores controls and resets their timeout', async () => {
  jest.useFakeTimers();
  try {
    await act(async () => { renderer = create(<Video />); });
    act(() => jest.advanceTimersByTime(3000));
    expect(control('Play')).toBeUndefined();
    act(() => trackListener({ ...video, url: 'file:///another.mp4' }, 1, 'auto-advance'));
    expect(control('Play')).toBeDefined();
    act(() => renderer.unmount());
    jest.mocked(getTrackPlayer().getProgress).mockClear();
    act(() => jest.advanceTimersByTime(6000));
    expect(getTrackPlayer().getProgress).not.toHaveBeenCalled();
  } finally {
    jest.useRealTimers();
  }
});

test.each([25, 100])('scrubber holds seek target %s until native progress catches up', async destination => {
  jest.useFakeTimers();
  try {
    let finishSeek!: () => void;
    jest.mocked(getTrackPlayer().seekTo).mockImplementation(() => new Promise<void>(resolve => { finishSeek = resolve; }));
    await act(async () => { renderer = create(<Video />); });
    act(() => scrubber().props.onLayout({ nativeEvent: { layout: { width: 200 } } }));
    act(() => scrubber().props.onResponderGrant(touch(destination * 2)));
    act(() => scrubber().props.onResponderRelease(touch(destination * 2)));
    expect(scrubber().props.accessibilityValue.now).toBe(destination);
    act(() => jest.advanceTimersByTime(500));
    expect(scrubber().props.accessibilityValue.now).toBe(destination);
    // Completion alone is not proof that getProgress has caught up.
    await act(async () => { finishSeek(); });
    act(() => jest.advanceTimersByTime(500));
    expect(scrubber().props.accessibilityValue.now).toBe(destination);
    jest.mocked(getTrackPlayer().getProgress).mockReturnValue({ position: destination, duration: 100, buffered: 0 });
    act(() => jest.advanceTimersByTime(500));
    expect(scrubber().props.accessibilityValue.now).toBe(destination);
    jest.mocked(getTrackPlayer().getProgress).mockReturnValue({ position: destination - 2, duration: 100, buffered: 0 });
    act(() => jest.advanceTimersByTime(500));
    expect(scrubber().props.accessibilityValue.now).toBe(destination - 2);
  } finally {
    act(() => renderer.unmount());
    jest.useRealTimers();
  }
});

test('a failed seek restores native progress and reports the error', async () => {
  const error = new Error('Seek failed');
  const onControlError = jest.fn();
  jest.mocked(getTrackPlayer().seekTo).mockRejectedValue(error);
  await act(async () => { renderer = create(<Video onControlError={onControlError} />); });
  act(() => scrubber().props.onLayout({ nativeEvent: { layout: { width: 200 } } }));
  act(() => scrubber().props.onResponderGrant(touch(50)));
  await act(async () => { scrubber().props.onResponderRelease(touch(50)); });
  expect(scrubber().props.accessibilityValue.now).toBe(95);
  expect(onControlError).toHaveBeenCalledWith(error);
});

test('a previous failed seek cannot clear a newer seek target', async () => {
  let failFirst!: (error: Error) => void;
  jest.mocked(getTrackPlayer().seekTo).mockImplementationOnce(() => new Promise<void>((_, reject) => { failFirst = reject; }));
  await act(async () => { renderer = create(<Video onControlError={() => {}} />); });
  act(() => scrubber().props.onLayout({ nativeEvent: { layout: { width: 200 } } }));
  act(() => scrubber().props.onResponderGrant(touch(50)));
  act(() => scrubber().props.onResponderRelease(touch(50)));
  act(() => scrubber().props.onResponderGrant(touch(100)));
  await act(async () => { scrubber().props.onResponderRelease(touch(100)); });
  await act(async () => { failFirst(new Error('Old seek failed')); });
  expect(scrubber().props.accessibilityValue.now).toBe(50);
});
