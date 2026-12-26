/** Where the camera stands, in degrees. */
export interface FlameView {
	/** The camera goes round the flame, to the right of the reader for positive values. 0 is the front. */
	yaw: number;
	/** How far the camera looks down. Negative values look up. */
	pitch: number;
}
/** The view of the still pictures. */
export const FRONT_VIEW = { yaw: 0, pitch: 9.5 } as const satisfies FlameView;
/** The pitch stays in this range, so that the figure stays in the picture. */
export const PITCH_RANGE = { min: -15, max: 45 } as const;
