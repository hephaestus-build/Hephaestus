import { useNow } from "@/lib/hooks/use-now";
import { formatUtcShortDay } from "@/lib/dates";
import { capitalise } from "@/lib/text";

import type { TimeBucketSize } from "@/api/types.gen";
import { PlotInView } from "./PlotInView";
import { countPlot } from "./plots";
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
}

/**
 * One count over days, weeks or months, as small bars in a stat tile.
 *
 * **Use it** under the figure of a `StatTile`, to show how the figure came about over the period.
 * **Not for** a cell of a table: use `Spark`. Not for two or more series, axes or a legend: use `Chart`.
 *
 * A track without a bar means zero. A gap means that the server withheld the count. The buckets are UTC.
 * The axis has the first and the last day only: the page says `UTC_DAYS_NOTE` once.
 * Give a summary in text beside the chart for a reader who cannot see the bars.
 */
export function BucketBars({
	rows,
	bucket,
	span,
	name,
	fill,
	withheldLabel = "Count withheld",
}: BucketBarsProps) {
	const nowMs = useNow();
	const first = rows.at(0);
	const today = new Date(nowMs).setUTCHours(0, 0, 0, 0);
	// A span that ends before today, a custom period, names its last day instead of "Today".
	let lastDay = "Today";
	if (span !== undefined && span.to.getTime() <= today) {
		const end = new Date(span.to.getTime() - 1);
		lastDay = formatUtcShortDay(end);
	}
	return (
		<div aria-hidden className="space-y-1">
			<PlotInView
				plot={countPlot}
				className="h-16"
				plotProps={{
					rows,
					name,
					fill,
					withheldLabel,
					bucketLabel: (start) => capitalise(utcBucketLabel(start, bucket, span)),
				}}
			/>
			{first !== undefined && (
				<div className="flex justify-between text-xs text-muted-foreground">
					<span>{utcStartLabel(new Date(first.start), bucket, nowMs)}</span>
					<span>{lastDay}</span>
				</div>
			)}
			{rows.some((row) => row.count === null) && (
				<p className="text-xs text-muted-foreground">Gaps: {withheldLabel}</p>
			)}
		</div>
	);
}
