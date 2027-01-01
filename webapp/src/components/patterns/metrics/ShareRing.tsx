import { cn } from "cn";

import { RING_CIRCUMFERENCE, type RingPart, ringArcs } from "./ring-arcs";

const RADIUS = RING_CIRCUMFERENCE / (2 * Math.PI);
const CENTER = 18;

/** A smaller ring has a thicker stroke, so that its arcs still read. */
const RING_SIZES = {
	lg: { diameter: 60, strokeWidth: 5 },
	md: { diameter: 44, strokeWidth: 5.5 },
	sm: { diameter: 36, strokeWidth: 6 },
} as const;

export interface ShareRingProps {
	/** In the order of the arcs. A part without a value draws none. */
	parts: readonly RingPart[];
	/** `lg` beside a summary, `md` in a table cell, `sm` in a row of a list. */
	size?: keyof typeof RING_SIZES;
	className?: string;
}

/**
 * How one whole divides into a few parts, as a ring: the round form of `ShareBar` for a place
 * that has no width for a bar. It is a picture only. Put the same numbers beside it as text,
 * because a screen reader skips the ring. Without a value it is one thin circle.
 */
export function ShareRing({ parts, size = "lg", className }: ShareRingProps) {
	const { diameter, strokeWidth } = RING_SIZES[size];
	const arcs = ringArcs(parts);
	return (
		<svg
			viewBox="-3 -3 42 42"
			width={diameter}
			height={diameter}
			className={cn("shrink-0 -rotate-90", className)}
			aria-hidden
		>
			{arcs.length === 0 ? (
				<circle
					cx={CENTER}
					cy={CENTER}
					r={RADIUS}
					fill="none"
					strokeWidth={1}
					className="stroke-current text-border"
				/>
			) : (
				arcs.map(({ key, colorClass, length, offset }) => (
					<circle
						key={key}
						cx={CENTER}
						cy={CENTER}
						r={RADIUS}
						fill="none"
						strokeWidth={strokeWidth}
						strokeDasharray={`${length} ${RING_CIRCUMFERENCE - length}`}
						strokeDashoffset={-offset}
						className={cn("stroke-current", colorClass)}
					/>
				))
			)}
		</svg>
	);
}
