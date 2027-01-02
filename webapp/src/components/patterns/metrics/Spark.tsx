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
 * The counted buckets, in runs without a gap: a line stops at a bucket that was not counted and
 * does not fall to zero there. A run of one bucket is a point.
 */
function runsOf(values: readonly (number | null)[]): { index: number; value: number }[][] {
	const runs: { index: number; value: number }[][] = [];
	let open = false;
	for (const [index, value] of values.entries()) {
		if (value === null) {
			open = false;
		} else if (open) {
			runs.at(-1)?.push({ index, value });
		} else {
			runs.push([{ index, value }]);
			open = true;
		}
	}
	return runs;
}

/**
 * A series in the height of a line of text, for a table cell or beside a figure.
 *
 * **Use it** to show the shape of one row over time: bars for counts of a few buckets, a line for a longer or smoother series.
 * **Not for** a comparison between rows: each spark has its own scale from zero. Not for a chart that a reader reads values from: use `BucketBars` or `Chart`.
 *
 * `label` says the series in words for a reader who cannot see it. A bucket that was not counted draws
 * nothing, and a line stops there instead of falling to zero. With `lastOpen`, the last bar is an outline,
 * because its bucket still runs. Each bucket has a fixed width, so give a narrow cell fewer buckets.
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
				<>
					{runsOf(values).map((run) =>
						run.length === 1 ? (
							<circle
								key={run[0]?.index}
								cx={(run[0]?.index ?? 0) * (BAR + GAP) + BAR / 2}
								cy={HEIGHT - height(run[0]?.value ?? 0)}
								r={1.5}
								fill="currentColor"
							/>
						) : (
							<polyline
								key={run[0]?.index}
								points={run
									.map(
										({ index, value }) =>
											`${index * (BAR + GAP) + BAR / 2},${HEIGHT - height(value)}`,
									)
									.join(" ")}
								fill="none"
								stroke="currentColor"
								strokeWidth={1.5}
								strokeLinejoin="round"
								strokeLinecap="round"
							/>
						),
					)}
				</>
			)}
		</svg>
	);
}
