"use strict";

import React from 'react';
import { Platform, StyleSheet, Text, View } from 'react-native';
import { jsx as _jsx, Fragment as _Fragment, jsxs as _jsxs } from "react/jsx-runtime";
/** Vector shapes keep transport icons sharp without requiring an icon font. */
export function VideoControlIcon({
  name,
  seconds
}) {
  const ios = Platform.OS === 'ios';
  const backwards = name === 'previous' || name === 'back';
  const track = name === 'previous' || name === 'next';
  const jump = name === 'back' || name === 'forward';
  return /*#__PURE__*/_jsx(View, {
    accessible: false,
    accessibilityElementsHidden: true,
    importantForAccessibility: "no-hide-descendants",
    pointerEvents: "none",
    style: styles.icon,
    children: jump ? /*#__PURE__*/_jsxs(_Fragment, {
      children: [/*#__PURE__*/_jsx(View, {
        style: [styles.arc, backwards ? styles.backArc : styles.forwardArc]
      }), /*#__PURE__*/_jsx(View, {
        style: [styles.arrow, backwards ? styles.backArrow : styles.forwardArrow]
      }), /*#__PURE__*/_jsx(Text, {
        accessible: false,
        numberOfLines: 1,
        adjustsFontSizeToFit: true,
        style: styles.seconds,
        children: seconds
      })]
    }) : name === 'pause' ? /*#__PURE__*/_jsxs(View, {
      style: styles.row,
      children: [/*#__PURE__*/_jsx(View, {
        style: [styles.pauseBar, ios && styles.rounded]
      }), /*#__PURE__*/_jsx(View, {
        style: [styles.pauseBar, ios && styles.rounded]
      })]
    }) : /*#__PURE__*/_jsxs(View, {
      style: [styles.row, backwards && styles.reverse],
      children: [/*#__PURE__*/_jsx(View, {
        style: [styles.triangle, track && styles.smallTriangle]
      }), track && ios && /*#__PURE__*/_jsx(View, {
        style: [styles.triangle, styles.smallTriangle]
      }), track && /*#__PURE__*/_jsx(View, {
        style: [styles.trackBar, ios && styles.rounded]
      })]
    })
  });
}
const styles = StyleSheet.create({
  icon: {
    width: 28,
    height: 28,
    alignItems: 'center',
    justifyContent: 'center'
  },
  row: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'center'
  },
  reverse: {
    transform: [{
      rotate: '180deg'
    }]
  },
  triangle: {
    width: 0,
    height: 0,
    borderTopWidth: 11,
    borderBottomWidth: 11,
    borderLeftWidth: 18,
    borderTopColor: 'transparent',
    borderBottomColor: 'transparent',
    borderLeftColor: 'white'
  },
  smallTriangle: {
    borderTopWidth: 9,
    borderBottomWidth: 9,
    borderLeftWidth: 10
  },
  trackBar: {
    width: 3,
    height: 18,
    backgroundColor: 'white'
  },
  pauseBar: {
    width: 6,
    height: 21,
    marginHorizontal: 3,
    backgroundColor: 'white'
  },
  rounded: {
    borderRadius: 1.5
  },
  arc: {
    position: 'absolute',
    width: 24,
    height: 24,
    borderRadius: 12,
    borderWidth: 2,
    borderColor: 'white',
    borderTopColor: 'transparent'
  },
  backArc: {
    transform: [{
      rotate: '-35deg'
    }]
  },
  forwardArc: {
    transform: [{
      rotate: '35deg'
    }]
  },
  arrow: {
    position: 'absolute',
    top: 0,
    width: 0,
    height: 0,
    borderTopWidth: 4,
    borderBottomWidth: 4,
    borderTopColor: 'transparent',
    borderBottomColor: 'transparent'
  },
  backArrow: {
    left: 2,
    borderRightWidth: 6,
    borderRightColor: 'white'
  },
  forwardArrow: {
    right: 2,
    borderLeftWidth: 6,
    borderLeftColor: 'white'
  },
  seconds: {
    color: 'white',
    fontSize: 10,
    fontWeight: '600',
    textAlign: 'center',
    width: 18,
    marginTop: 1,
    fontVariant: ['tabular-nums']
  }
});
//# sourceMappingURL=VideoControlIcon.js.map