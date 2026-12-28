import { Bar, BarChart, LabelList, XAxis, YAxis } from "recharts";

import { type ChartConfig, ChartContainer, ChartTooltip } from "@/components/ui/chart";
import { useNow } from "@/hooks/use-now";
import { formatUtcShortDay } from "@/lib/dates";
import { capitalise } from "@/lib/text";

import type { TimeBucketSize } from "@/api/types.gen";
import {
	BAR_RADIUS,
	BarTooltip,
	CountShape,
	MAX_BAR_SIZE,
	PeakLabel,
	peakValue,
	TRACK_FILL,
	trackRows,
} from "./bar-chart";
import { type DateSpan, utcBucketLabel, utcStartLabel } from "./time-buckets";

export interface BucketBarsProps {
	/**
	 * One count per bucket, oldest first, each keyed by its start in milliseconds; `null` for a
	 * count the server withholds.
	 */
	rows: readonly { start: number; count: number | null }[];
	bucket: TimeBucketSize;
	/** What a withheld bucket reads as, in its tooltip and under the chart. */
	withheldLabel?: string;
	/** The span the counts were read for, which the tooltip clips a partial bucket to. */
	span: DateSpan | undefined;
	/** What a bar counts, in the tooltip: "Merged", "Reviews". */
	name: string;
	/** The bars' colour: a theme token, which answers to `.dark` itself. */
	fill: string;
	/** The aligned preceding counts, when both windows have comparable buckets. */
	previous?: readonly (number | null)[];
	selected?: number;
	onSelect?: (start: number) => void;
}

/**
 * Show a single count over UTC days, weeks or months in a stat tile.
 * A track without a bar means zero. A gap means the count was withheld.
 * Provide a text summary alongside the chart for readers who cannot see the bars.
 */
export function BucketBars({
	rows,
	bucket,
	span,
	name,
	fill,
	previous,
	selected,
	onSelect,
	withheldLabel = "Count withheld",
}: BucketBarsProps) {
	const nowMs = useNow();
	const tracked = trackRows(rows);
	const data = tracked.map((row, index) => ({
		...row,
		previous: previous?.[index] ?? null,
	}));
	const first = rows.at(0);
	const today = new Date(nowMs).setUTCHours(0, 0, 0, 0);
	// A span that ends before today, a custom range, names its last day instead of "Today".
	let lastDay = "Today";
	if (span !== undefined && span.to.getTime() <= today) {
		const end = new Date(span.to.getTime() - 1);
		lastDay = formatUtcShortDay(end);
	}
	const config = { count: { label: name, color: fill } } satisfies ChartConfig;
	return (
		<div aria-hidden className="space-y-1">
			<ChartContainer config={config} className="aspect-auto h-16 w-full">
				<BarChart
					data={data}
					margin={{ top: 16, right: 4, bottom: 0, left: 4 }}
					barCategoryGap="20%"
					accessibilityLayer={false}
					onClick={
						onSelect &&
						((event) => {
							const label = Number(event.activeLabel);
							if (rows.some(({ start }) => start === label)) {
								onSelect(label);
							}
						})
					}
				>
					<XAxis dataKey="start" hide />
					<YAxis hide domain={[0, "dataMax"]} />
					<ChartTooltip
						cursor={false}
						content={
							<BarTooltip
								name={name}
								withheldLabel={withheldLabel}
								bucketLabel={(start) => capitalise(utcBucketLabel(start, bucket, span))}
							/>
						}
					/>
					{previous !== undefined && (
						<Bar
							dataKey="previous"
							fill="transparent"
							stroke="var(--color-muted-foreground)"
							maxBarSize={MAX_BAR_SIZE}
							radius={BAR_RADIUS}
							isAnimationActive={false}
						/>
					)}
					<Bar
						dataKey="count"
						stackId="track"
						fill={fill}
						maxBarSize={MAX_BAR_SIZE}
						shape={<CountShape selected={selected} />}
						isAnimationActive={false}
					>
						<LabelList valueAccessor={peakValue(tracked)} content={<PeakLabel />} />
					</Bar>
					<Bar
						dataKey="rest"
						stackId="track"
						fill={TRACK_FILL}
						radius={BAR_RADIUS}
						maxBarSize={MAX_BAR_SIZE}
						isAnimationActive={false}
					/>
				</BarChart>
			</ChartContainer>
			{first !== undefined && (
				<div className="flex justify-between text-xs text-muted-foreground">
					<span>{utcStartLabel(new Date(first.start), bucket, nowMs)}</span>
					<span>UTC {bucket.toLowerCase()}s</span>
					<span>{lastDay}</span>
				</div>
			)}
			{rows.some((row) => row.count === null) && (
				<p className="text-xs text-muted-foreground">Gaps: {withheldLabel}</p>
			)}
		</div>
	);
}
