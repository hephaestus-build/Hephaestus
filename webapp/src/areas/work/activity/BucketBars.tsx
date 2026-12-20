import { startOfDay } from "date-fns";
import { Bar, BarChart, LabelList, XAxis, YAxis } from "recharts";

import { useNow } from "@/components/common/use-now";
import { type ChartConfig, ChartContainer, ChartTooltip } from "@/components/ui/chart";
import { formatUtcShortDay } from "@/lib/dates";
import { capitalise } from "@/lib/text";

import {
	BUCKET_SIZE_DEFS,
	type BucketSize,
	bucketLabel,
	type DateSpan,
	startLabel,
	trackRows,
	utcBucketLabel,
	utcStartLabel,
} from "./activity-buckets";
import {
	BAR_RADIUS,
	BarTooltip,
	CountShape,
	MAX_BAR_SIZE,
	PeakLabel,
	peakValue,
	TRACK_FILL,
} from "./activity-chart";

export interface BucketBarsProps {
	/**
	 * One count per bucket, oldest first, each keyed by its start in milliseconds; `null` for a
	 * count the server withholds.
	 */
	rows: readonly { start: number; count: number | null }[];
	bucket: BucketSize;
	/** The buckets start at UTC midnight, and are named by their UTC days. */
	utc?: boolean;
	/** What a withheld bucket reads as, in its tooltip and under the chart. */
	withheldLabel?: string;
	/** The span the counts were read for, which the tooltip clips a partial bucket to. */
	span: DateSpan | undefined;
	/** What a bar counts, in the tooltip: "Merged", "Reviews". */
	name: string;
	/** The bars' colour: a theme token, which answers to `.dark` itself. */
	fill: string;
}

/**
 * A stat tile's chart: one column per bucket on its own scale from zero, each standing in a faint
 * full-height track so an empty day reads as present and zero, over the range's first bucket and
 * its last day, "Today" for a range that ends now. Only the peak carries its value; the tile's number and its sentence carry the rest, so
 * the chart is hidden from assistive technology.
 */
export function BucketBars({
	rows,
	bucket,
	span,
	name,
	fill,
	utc = false,
	withheldLabel,
}: BucketBarsProps) {
	const nowMs = useNow();
	const tracked = trackRows(rows);
	const first = rows.at(0);
	const today = utc ? new Date(nowMs).setUTCHours(0, 0, 0, 0) : startOfDay(nowMs).getTime();
	// A span that ends before today, a custom range, names its last day instead of "Today".
	let lastDay = "Today";
	if (span !== undefined && span.to.getTime() <= today) {
		const end = new Date(span.to.getTime() - 1);
		lastDay = utc ? formatUtcShortDay(end) : startLabel(end, "DAY", nowMs);
	}
	const config = { count: { label: name, color: fill } } satisfies ChartConfig;
	return (
		<div aria-hidden className="space-y-1">
			<ChartContainer config={config} className="aspect-auto h-16 w-full">
				<BarChart
					data={tracked}
					margin={{ top: 16, right: 4, bottom: 0, left: 4 }}
					barCategoryGap="20%"
					accessibilityLayer={false}
				>
					<XAxis dataKey="start" hide />
					<YAxis hide domain={[0, "dataMax"]} />
					<ChartTooltip
						cursor={false}
						content={
							<BarTooltip
								name={name}
								withheldLabel={withheldLabel}
								bucketLabel={(start) =>
									capitalise(
										utc ? utcBucketLabel(start, bucket, span) : bucketLabel(start, bucket, span),
									)
								}
							/>
						}
					/>
					<Bar
						dataKey="count"
						stackId="track"
						fill={fill}
						maxBarSize={MAX_BAR_SIZE}
						shape={<CountShape />}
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
					<span>
						{utc
							? utcStartLabel(new Date(first.start), bucket, nowMs)
							: startLabel(new Date(first.start), bucket, nowMs)}
					</span>
					{utc && <span>UTC {BUCKET_SIZE_DEFS[bucket].noun}s</span>}
					<span>{lastDay}</span>
				</div>
			)}
			{withheldLabel !== undefined && rows.some((row) => row.count === null) && (
				<p className="text-xs text-muted-foreground">Gaps: {withheldLabel}</p>
			)}
		</div>
	);
}
