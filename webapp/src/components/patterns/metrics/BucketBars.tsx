import { useNow } from "@/hooks/use-now";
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
	/**
	 * Where the note on gaps stands. Tiles of one row set `over`: the chart then ends where the
	 * charts of the tiles without a gap end.
	 */
	gapsNote?: "under" | "over";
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
	withheldLabel = "Count withheld",
	gapsNote = "under",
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
	const note = rows.some((row) => row.count === null) && (
		<p className="text-xs text-muted-foreground">Gaps: {withheldLabel}</p>
	);
	return (
		<div aria-hidden className="space-y-1">
			{gapsNote === "over" && note}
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
					<span>UTC {bucket.toLowerCase()}s</span>
					<span>{lastDay}</span>
				</div>
			)}
			{gapsNote === "under" && note}
		</div>
	);
}
