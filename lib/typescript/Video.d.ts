import React from 'react';
import { type ViewProps } from 'react-native';
export interface VideoProps extends ViewProps {
    /** Show track navigation, play/pause, and configured interval controls. Default true. */
    controls?: boolean;
    /** Receives rejected transport actions. Defaults to logging a warning. */
    onControlError?: (error: unknown) => void;
}
/** Displays the active queue track's video with shared-player transport controls.
 * Give the view a size using style. Renders nothing for audio/empty queues.
 */
export declare function Video({ controls, onControlError, style, children, ...props }: VideoProps): React.JSX.Element | null;
//# sourceMappingURL=Video.d.ts.map