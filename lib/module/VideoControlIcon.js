"use strict";

import React from 'react';
import { Platform, StyleSheet, Text, View } from 'react-native';
import { jsx as _jsx, jsxs as _jsxs, Fragment as _Fragment } from "react/jsx-runtime";
/** Vector shapes keep transport icons sharp without requiring an icon font. */
export function VideoControlIcon({
  name,
  seconds
}) {
  const ios = Platform.OS === 'ios';
  const backwards = name === 'previous' || name === 'back';
  const track = name === 'previous' || name === 'next';
  const jump = name === 'back' || name === 'forward';
  const fullscreen = name === 'fullscreen' || name === 'fullscreen-exit';
  const collapse = name === 'fullscreen-exit';
  return /*#__PURE__*/_jsx(View, {
    accessible: false,
    accessibilityElementsHidden: true,
    importantForAccessibility: "no-hide-descendants",
    pointerEvents: "none",
    style: styles.icon,
    children: fullscreen ? ios ?
    /*#__PURE__*/
    // iOS uses diagonal expand/contract arrows.
    _jsxs(_Fragment, {
      children: [/*#__PURE__*/_jsxs(View, {
        style: [styles.diagonalArrow, styles.upperArrow, collapse && styles.inwardArrow],
        children: [/*#__PURE__*/_jsx(View, {
          style: styles.diagonalShaft
        }), /*#__PURE__*/_jsx(View, {
          style: styles.diagonalHead
        })]
      }), /*#__PURE__*/_jsxs(View, {
        style: [styles.diagonalArrow, styles.lowerArrow, collapse && styles.outwardArrow],
        children: [/*#__PURE__*/_jsx(View, {
          style: styles.diagonalShaft
        }), /*#__PURE__*/_jsx(View, {
          style: styles.diagonalHead
        })]
      })]
    }) :
    /*#__PURE__*/
    // Material fullscreen/fullscreen_exit use four right-angle corners.
    _jsxs(_Fragment, {
      children: [/*#__PURE__*/_jsx(View, {
        style: [styles.corner, styles.topLeft, collapse && styles.contractCorner]
      }), /*#__PURE__*/_jsx(View, {
        style: [styles.corner, styles.topRight, collapse && styles.contractCorner]
      }), /*#__PURE__*/_jsx(View, {
        style: [styles.corner, styles.bottomLeft, collapse && styles.contractCorner]
      }), /*#__PURE__*/_jsx(View, {
        style: [styles.corner, styles.bottomRight, collapse && styles.contractCorner]
      })]
    }) : jump ? /*#__PURE__*/_jsxs(_Fragment, {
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
  corner: {
    position: 'absolute',
    width: 8,
    height: 8,
    borderColor: 'white'
  },
  topLeft: {
    top: 4,
    left: 4,
    borderTopWidth: 2,
    borderLeftWidth: 2
  },
  topRight: {
    top: 4,
    right: 4,
    borderTopWidth: 2,
    borderRightWidth: 2
  },
  bottomLeft: {
    bottom: 4,
    left: 4,
    borderBottomWidth: 2,
    borderLeftWidth: 2
  },
  bottomRight: {
    bottom: 4,
    right: 4,
    borderBottomWidth: 2,
    borderRightWidth: 2
  },
  contractCorner: {
    transform: [{
      rotate: '180deg'
    }]
  },
  diagonalArrow: {
    position: 'absolute',
    width: 11,
    height: 11
  },
  upperArrow: {
    top: 3,
    right: 3
  },
  lowerArrow: {
    bottom: 3,
    left: 3,
    transform: [{
      rotate: '180deg'
    }]
  },
  inwardArrow: {
    transform: [{
      rotate: '180deg'
    }]
  },
  outwardArrow: {
    transform: [{
      rotate: '0deg'
    }]
  },
  diagonalShaft: {
    position: 'absolute',
    width: 13,
    height: 2,
    top: 4.5,
    left: -1,
    backgroundColor: 'white',
    borderRadius: 1,
    transform: [{
      rotate: '-45deg'
    }]
  },
  diagonalHead: {
    position: 'absolute',
    top: 0,
    right: 0,
    width: 8,
    height: 8,
    borderTopWidth: 2,
    borderRightWidth: 2,
    borderColor: 'white',
    borderRadius: 1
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