import { cn } from "cn";

import { type QuestionStatusCounts, questionStatusSegments } from "./question-status";

/** The ring is drawn on a circumference of 100, so a share in percent is the length of an arc. */
const RADIUS = 100 / (2 * Math.PI);
const CENTER = 18;

/** The stroke of the small ring is thicker, so that its arcs still read in a row of a list. */
const RING_SIZES = {
	lg: { diameter: 60, strokeWidth: 5 },
	sm: { diameter: 36, strokeWidth: 6 },
} as const;

export interface QuestionStatusRingProps {
	/** How many questions have each status (`countQuestionStatuses`). */
	counts: QuestionStatusCounts;
	/** `lg` in a summary, `sm` in a row of a list. */
	size?: keyof typeof RING_SIZES;
	className?: string;
}

/**
 * One arc for each status that has a question, what needs attention first. It shows how many
 * questions have a status, and it is never one figure for a person. The counts stand beside it as
 * text, so a screen reader skips the ring. Without a question it is one thin circle.
 */
export function QuestionStatusRing({ counts, size = "lg", className }: QuestionStatusRingProps) {
	const { diameter, strokeWidth } = RING_SIZES[size];
	const segments = questionStatusSegments(counts);
	const total = segments.reduce((sum, { count }) => sum + count, 0);
	const gap = segments.length > 1 ? 3 : 0;
	let start = 0;
	const arcs = segments.map(({ status, count, colorClass }) => {
		const share = (count / total) * 100;
		const length = Math.max(share - gap, 0.5);
		const arc = { status, colorClass, length, offset: start + (share - length) / 2 };
		start += share;
		return arc;
	});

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
				arcs.map(({ status, colorClass, length, offset }) => (
					<circle
						key={status}
						cx={CENTER}
						cy={CENTER}
						r={RADIUS}
						fill="none"
						strokeWidth={strokeWidth}
						strokeDasharray={`${length} ${100 - length}`}
						strokeDashoffset={-offset}
						className={cn("stroke-current", colorClass)}
					/>
				))
			)}
		</svg>
	);
}
