import React from 'react';
import { Platform, StyleSheet, Text, View } from 'react-native';

export type VideoControlIconName = 'previous' | 'next' | 'play' | 'pause' | 'back' | 'forward';

/** Vector shapes keep transport icons sharp without requiring an icon font. */
export function VideoControlIcon({ name, seconds }: {
  name: VideoControlIconName;
  seconds?: number;
}) {
  const ios = Platform.OS === 'ios';
  const backwards = name === 'previous' || name === 'back';
  const track = name === 'previous' || name === 'next';
  const jump = name === 'back' || name === 'forward';
  return (
    <View
      accessible={false}
      accessibilityElementsHidden
      importantForAccessibility="no-hide-descendants"
      pointerEvents="none"
      style={styles.icon}
    >
      {jump ? (
        <>
          <View style={[styles.arc, backwards ? styles.backArc : styles.forwardArc]} />
          <View style={[styles.arrow, backwards ? styles.backArrow : styles.forwardArrow]} />
          <Text accessible={false} numberOfLines={1} adjustsFontSizeToFit
            style={styles.seconds}>{seconds}</Text>
        </>
      ) : name === 'pause' ? (
        <View style={styles.row}>
          <View style={[styles.pauseBar, ios && styles.rounded]} />
          <View style={[styles.pauseBar, ios && styles.rounded]} />
        </View>
      ) : (
        <View style={[styles.row, backwards && styles.reverse]}>
          <View style={[styles.triangle, track && styles.smallTriangle]} />
          {track && ios && <View style={[styles.triangle, styles.smallTriangle]} />}
          {track && <View style={[styles.trackBar, ios && styles.rounded]} />}
        </View>
      )}
    </View>
  );
}

const styles = StyleSheet.create({
  icon: { width: 28, height: 28, alignItems: 'center', justifyContent: 'center' },
  row: { flexDirection: 'row', alignItems: 'center', justifyContent: 'center' },
  reverse: { transform: [{ rotate: '180deg' }] },
  triangle: {
    width: 0, height: 0, borderTopWidth: 11, borderBottomWidth: 11,
    borderLeftWidth: 18, borderTopColor: 'transparent',
    borderBottomColor: 'transparent', borderLeftColor: 'white',
  },
  smallTriangle: { borderTopWidth: 9, borderBottomWidth: 9, borderLeftWidth: 10 },
  trackBar: { width: 3, height: 18, backgroundColor: 'white' },
  pauseBar: { width: 6, height: 21, marginHorizontal: 3, backgroundColor: 'white' },
  rounded: { borderRadius: 1.5 },
  arc: {
    position: 'absolute', width: 24, height: 24, borderRadius: 12,
    borderWidth: 2, borderColor: 'white', borderTopColor: 'transparent',
  },
  backArc: { transform: [{ rotate: '-35deg' }] },
  forwardArc: { transform: [{ rotate: '35deg' }] },
  arrow: {
    position: 'absolute', top: 0, width: 0, height: 0,
    borderTopWidth: 4, borderBottomWidth: 4,
    borderTopColor: 'transparent', borderBottomColor: 'transparent',
  },
  backArrow: { left: 2, borderRightWidth: 6, borderRightColor: 'white' },
  forwardArrow: { right: 2, borderLeftWidth: 6, borderLeftColor: 'white' },
  seconds: {
    color: 'white', fontSize: 10, fontWeight: '600', textAlign: 'center',
    width: 18, marginTop: 1, fontVariant: ['tabular-nums'],
  },
});
