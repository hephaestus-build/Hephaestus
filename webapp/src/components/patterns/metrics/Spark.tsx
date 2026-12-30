import { cn } from "cn";

export interface SparkProps {
	/** One value per bucket, oldest first. `null` is a bucket that was not counted. */
	values: readonly (number | null)[];
	/** What the line says in words, for a reader who cannot see it: "12 weeks, busiest 14". */
	label: string;
	/** Bars for counts of a few buckets, a line for a longer or smoother series. */
	shape?: "bars" | "line";
	/** The last bucket is still running, so it is drawn open. */
	lastOpen?: boolean;
	className?: string;
}

const HEIGHT = 20;
const BAR = 4;
const GAP = 2;

/**
 * A series in the height of a line of text, for a table cell or beside a figure. It has its own
 * scale from zero: it shows the shape of one row over time and never a comparison with the next
 * row. A plain SVG, because a chart library per row of a long table costs more than the marks.
 */
export function Spark({ values, label, shape = "bars", lastOpen = false, className }: SparkProps) {
	const peak = Math.max(0, ...values.map((value) => value ?? 0));
	const width = values.length * (BAR + GAP) - GAP;
	const height = (value: number) => (peak === 0 ? 0 : Math.max(1.5, (value / peak) * HEIGHT));
	return (
		<svg
			role="img"
			aria-label={label}
			viewBox={`0 0 ${Math.max(width, BAR)} ${HEIGHT}`}
			width={Math.max(width, BAR)}
			height={HEIGHT}
			className={cn("shrink-0 overflow-visible text-chart-3", className)}
		>
			{shape === "bars" ? (
				values.map((value, index) => {
					const x = index * (BAR + GAP);
					if (value === null) {
						return null;
					}
					const open = lastOpen && index === values.length - 1;
					return value === 0 ? (
						<rect key={index} x={x} y={HEIGHT - 1} width={BAR} height={1} className="fill-border" />
					) : (
						<rect
							key={index}
							x={open ? x + 0.5 : x}
							y={HEIGHT - height(value) + (open ? 0.5 : 0)}
							width={open ? BAR - 1 : BAR}
							height={height(value) - (open ? 0.5 : 0)}
							rx={1}
							fill={open ? "none" : "currentColor"}
							stroke={open ? "currentColor" : undefined}
							strokeWidth={open ? 1 : undefined}
						/>
					);
				})
			) : (
				<polyline
					points={values
						.map(
							(value, index) => `${index * (BAR + GAP) + BAR / 2},${HEIGHT - height(value ?? 0)}`,
						)
						.join(" ")}
					fill="none"
					stroke="currentColor"
					strokeWidth={1.5}
					strokeLinejoin="round"
					strokeLinecap="round"
				/>
			)}
		</svg>
	);
}
