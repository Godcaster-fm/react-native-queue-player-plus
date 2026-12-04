import React from 'react';
export type VideoControlIconName = 'previous' | 'next' | 'play' | 'pause' | 'back' | 'forward' | 'fullscreen' | 'fullscreen-exit';
/** Vector shapes keep transport icons sharp without requiring an icon font. */
export declare function VideoControlIcon({ name, seconds }: {
    name: VideoControlIconName;
    seconds?: number;
}): React.JSX.Element;
//# sourceMappingURL=VideoControlIcon.d.ts.map