"use strict";

import { AppRegistry, Platform } from 'react-native';
import { getTrackPlayer } from "./clients.js";
/**
 * Headless task name shared with the Android `PlaybackService`. Must
 * match `PlaybackService.HEADLESS_TASK_NAME` exactly — Media3's
 * `MediaLibraryService` cold-wakes the JS bridge by spawning a
 * `HeadlessJsTaskService` task with this name when an automotive /
 * voice controller (Android Auto, Google Assistant) connects before
 * any Activity has booted React.
 */
const HEADLESS_TASK_NAME = 'RNQueuePlayerHeadlessTask';
let headlessTaskRegistered = false;

/**
 * Data the native `PlaybackService` hands the headless task:
 * `wakeAction` is the intent action that woke JS, `wakePackage` the
 * connecting controller (e.g. Android Auto's
 * `com.google.android.projection.gearhead`) when known.
 */

let headlessTask = null;

/**
 * Register the headless task. Runs when this module is first imported
 * so the task exists by the time React Native starts it: RN starts a
 * headless task right after the bundle evaluates, and one registered
 * later (for example after async app startup) is dropped with "No task
 * registered for key RNQueuePlayerHeadlessTask".
 *
 * The body runs the consumer's task from `setHeadlessTask`, if any.
 * While it is pending the native service stays alive, so the consumer
 * can finish booting its services before the idle check runs.
 */
function ensureHeadlessTaskRegistered() {
  if (headlessTaskRegistered) return;
  headlessTaskRegistered = true;
  if (Platform.OS !== 'android') return;
  AppRegistry.registerHeadlessTask(HEADLESS_TASK_NAME, () => async data => {
    if (headlessTask) {
      await headlessTask(data ?? {});
    }
    await holdWhileCarConnected();
  });
}

/** How often the headless task re-checks the car connection. */
const CAR_POLL_MS = 5000;

/**
 * Keep the headless task pending while a car (or other headless
 * controller) is connected. With no resumed Activity, React Native
 * only runs JS timers while a headless task is active
 * (`JavaTimerManager`), so resolving early would freeze every
 * `setTimeout` / debounce the consumer relies on to push browse data,
 * restore the queue and so on while Android Auto is in use.
 */
async function holdWhileCarConnected() {
  const player = getTrackPlayer();
  while (isCarConnected(player)) {
    await new Promise(resolve => setTimeout(resolve, CAR_POLL_MS));
  }
}
function isCarConnected(player) {
  try {
    return player.isCarConnected();
  } catch {
    return false;
  }
}
ensureHeadlessTaskRegistered();

/**
 * **Android-only.** Set the body of the headless task the native
 * `PlaybackService` starts when Android Auto, Wear or Assistant wakes
 * the app with no React context running. Call it at the top level of
 * the app's entry file, not after an `await`, so it is in place when
 * the task starts. Typically it awaits the app's startup so the player
 * and `registerPlaybackService` are ready:
 *
 *     setHeadlessTask(async () => { await initializeApp(); });
 *
 * A rejection is logged and swallowed. No-op on iOS.
 */
export function setHeadlessTask(task) {
  headlessTask = async data => {
    try {
      await task(data);
    } catch (e) {
      console.warn('[react-native-queue-player] headless task failed:', e);
    }
  };
}

/**
 * Handler the consumer registers to service automotive (CarPlay /
 * Android Auto) and voice-assistant requests.
 *
 * Each field is optional — the consumer wires only the cases it cares
 * about. When a callback is omitted the lib does not subscribe; the
 * native side's behaviour for the unhandled request is platform-
 * specific (see CarPlay / Android Auto integration docs).
 *
 * The contract for each callback matches the corresponding
 * `TrackPlayer.onXxx` Hybrid callback.
 */

/**
 * Factory that returns the handler. Invoked synchronously the first
 * time `registerPlaybackService` runs and again on every subsequent
 * registration. The factory indirection lets the consumer defer the
 * service module's imports via `require()`, keeping the cold-start
 * bundle small:
 *
 *     registerPlaybackService(() => require('./carPlaybackHandler').default);
 */

let registeredDisposers = [];
function disposeAll(disposers) {
  for (const dispose of disposers) {
    try {
      dispose();
    } catch (e) {
      // A disposer throwing usually signals a leaked native subscription —
      // surface it so it shows up in production logs rather than vanish.
      console.warn('[react-native-queue-player] playback-service disposer threw:', e);
    }
  }
}

/**
 * Per-node browse item cap used as the JS-console warning threshold.
 * Android's native cap (`PlaybackServiceCallback.MAX_ITEMS_PER_NODE`) is
 * exactly this; iOS truncates against `CPListTemplate.maximumItemCount`,
 * read at runtime (currently 500), so this is the shared warning
 * threshold, not an exact iOS guarantee.
 */
const MAX_ITEMS_PER_NODE = 500;

/**
 * parentIds already warned about, so the over-cap log fires once each.
 * Reset on (re)register / unregister so its lifetime tracks the active
 * registration — a re-registered, still-over-cap node warns again.
 */
const overCapNodesWarned = new Set();

/**
 * Wrap a consumer `onBrowseRequest` so an over-cap result surfaces a
 * one-time warning in the JS console (Metro), where a React Native dev
 * looks — the native side already logs it and does the actual
 * truncation. Returns the consumer's items unchanged, and stays
 * transparent on the error path (a rejection propagates untouched).
 */
function withBrowseCapWarning(onBrowseRequest) {
  return async parentId => {
    const items = await onBrowseRequest(parentId);
    if (Array.isArray(items) && items.length > MAX_ITEMS_PER_NODE && !overCapNodesWarned.has(parentId)) {
      overCapNodesWarned.add(parentId);
      console.warn(`[react-native-queue-player] Browse node "${parentId}" returned ` + `${items.length} items, over the ~${MAX_ITEMS_PER_NODE}-item per-node ` + `cap (Android Auto requests whole nodes; CarPlay caps a CPListTemplate ` + `at its runtime maximumItemCount). Items past the cap are dropped on ` + `the car screen — use a hierarchical browse (A–Z / by-artist) for ` + `larger catalogs.`);
    }
    return items;
  };
}

/**
 * Register the playback-service handler. Idempotent — calling again
 * disposes the prior subscriptions and re-subscribes from the new
 * factory. Single-threaded JS guarantees serialised execution; do not
 * call from multiple JS workers.
 *
 * Consumers typically call this once at app boot from `index.js`:
 *
 *     import { registerPlaybackService } from 'react-native-queue-player';
 *     registerPlaybackService(() => require('./carPlaybackHandler').default);
 *
 * If the factory throws, the previously-registered handler stays
 * active (no swap is performed). This keeps a misbehaving consumer
 * service module from leaving the lib with no automotive surface.
 */
export function registerPlaybackService(factory) {
  ensureHeadlessTaskRegistered();
  // Resolve the handler FIRST. If the factory throws, the prior
  // subscriptions stay intact rather than getting torn down with no
  // replacement.
  const handler = factory();
  const player = getTrackPlayer();

  // Build the new disposer list locally and atomically swap into the
  // module-scope reference at the end. This avoids a partially-installed
  // state if a subscription call throws midway through.
  const next = [];
  if (handler.onBrowseRequest) {
    next.push(player.onBrowseRequest(withBrowseCapWarning(handler.onBrowseRequest)));
  }
  if (handler.onSearchRequest) {
    next.push(player.onSearchRequest(handler.onSearchRequest));
  }
  if (handler.onPlayFromSearchRequest) {
    next.push(player.onPlayFromSearchRequest(handler.onPlayFromSearchRequest));
  }
  if (handler.onPlayFromIdRequest) {
    next.push(player.onPlayFromIdRequest(handler.onPlayFromIdRequest));
  }
  if (handler.onCarConnect) {
    next.push(player.onCarConnect(handler.onCarConnect));
  }
  if (handler.onCarDisconnect) {
    next.push(player.onCarDisconnect(handler.onCarDisconnect));
  }
  if (handler.onServiceReady) {
    next.push(player.onServiceReady(handler.onServiceReady));
  }
  const prior = registeredDisposers;
  registeredDisposers = next;
  overCapNodesWarned.clear();
  disposeAll(prior);
}

/** Tear down the registered handler. Mainly for tests + clean shutdown. */
export function unregisterPlaybackService() {
  const prior = registeredDisposers;
  registeredDisposers = [];
  overCapNodesWarned.clear();
  disposeAll(prior);
}
//# sourceMappingURL=playbackService.js.map