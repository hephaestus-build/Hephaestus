import { cn } from "cn";
import type { ReactNode } from "react";
import { PlotInView } from "@/components/patterns/metrics/PlotInView";
import { seriesPlot } from "@/components/patterns/metrics/plots";
import { utcStartLabel } from "@/components/patterns/metrics/time-buckets";
import { TableCell } from "@/components/ui/table";
import { formatUtcShortDay } from "@/lib/dates";
import { formatNumber } from "@/lib/numbers";

import type { Interval } from "./activity-action-chart";
import { useActivityGrammar } from "./activity-grammar";
import { type ActivityKind, activityKind } from "./activity-kind-defs";
import { ACTIVITY_TONES } from "./activity-tones";

/** One kind of a trend: its total, and its count in each day or week. */
interface TrendSeries {
	kind: ActivityKind;
	count: number;
}

interface TrendBucket {
	start: Date;
	kinds: readonly TrendSeries[];
}

/** "+4", "−2", "0": a change as a figure writes it, with a true minus sign. */
export function signed(difference: number): string {
	if (difference === 0) {
		return "0";
	}
	return difference > 0 ? `+${formatNumber(difference)}` : `−${formatNumber(-difference)}`;
}

/**
 * One kind's row: its icon, name and total, beside its columns on the category's shared scale, with
 * a hairline at zero and at the scale's top, the top's value beside it, and the dates under the
 * last row only.
 */
export function KindRow({
	series,
	buckets,
	...row
}: Omit<SeriesRowProps, "icon" | "name" | "ink" | "fill" | "total" | "rows"> & {
	series: TrendSeries;
	buckets: readonly TrendBucket[];
}) {
	const def = activityKind(series.kind, useActivityGrammar());
	const Icon = def.icon;
	return (
		<SeriesRow
			{...row}
			icon={
				<Icon
					size={16}
					className={cn(
						"shrink-0",
						def.ink ?? (!(row.muted ?? !row.plot) && ACTIVITY_TONES[def.tone]),
					)}
				/>
			}
			name={def.label}
			ink={def.ink}
			fill={def.ink === undefined ? def.fill : "currentColor"}
			total={series.count}
			rows={buckets.flatMap((week) =>
				week.kinds
					.filter(({ kind }) => kind === series.kind)
					.map(({ count }) => ({ start: week.start.getTime(), count })),
			)}
		/>
	);
}

export interface SeriesRowProps {
	icon: ReactNode;
	name: string;
	/** A text colour class the bars take through `currentColor`. */
	ink?: string;
	fill: string;
	total: number;
	rows: readonly { start: number; count: number }[];
	interval: Interval;
	scaleMax: number;
	label: (start: Date) => string;
	/** Draw the columns. A row without them keeps its name and total. */
	plot: boolean;
	/** Step the name and total back. By default a row without columns does. */
	muted?: boolean;
	nowMs: number;
	/** The row that carries the dates. */
	last: boolean;
	/** Several rows on one scale name its top once. */
	scaleLabel?: boolean;
	/** The row leads its group. */
	strong?: boolean;
	/** A lower row, for many rows under each other. */
	dense?: boolean;
}

/** One series as a row: its name and total beside its columns. */
export function SeriesRow({
	icon,
	name,
	ink,
	fill,
	total,
	rows,
	interval,
	scaleMax,
	label,
	plot,
	muted = !plot,
	nowMs,
	last,
	scaleLabel = true,
	strong = false,
	dense = false,
}: SeriesRowProps) {
	return (
		<li
			className={cn(
				"grid gap-x-3 gap-y-1 @2xl:grid-cols-[12rem_minmax(0,1fr)]",
				muted && "text-muted-foreground",
			)}
		>
			<p
				className={cn(
					"flex items-center gap-2 self-start text-sm",
					dense ? "pt-0.5" : "pt-1",
					strong && "font-medium",
				)}
			>
				{icon}
				{name}
				<span className={cn("ml-auto tabular-nums", !muted && "font-semibold text-foreground")}>
					{formatNumber(total)}
				</span>
			</p>
			{plot && (
				<PlotInView
					plot={seriesPlot}
					className={cn(ink, HEIGHTS[dense ? "dense" : "roomy"][last ? 1 : 0])}
					plotProps={{
						rows,
						name,
						fill,
						scaleMax,
						scaleLine: scaleMax > 0 && total > 0,
						scaleLabel,
						bucketLabel: label,
						// The first tick carries the year when it is not this one, so a year of months
						// never reads "Sep" … "Sep".
						dateTick: last
							? (start, index) =>
									index === 0
										? utcStartLabel(new Date(start), interval, nowMs)
										: formatUtcShortDay(new Date(start))
							: undefined,
					}}
				/>
			)}
		</li>
	);
}

/** A row's height without and with the dates under it. */
const HEIGHTS = { roomy: ["h-10", "h-18"], dense: ["h-8", "h-16"] } as const;

/** A count in the table: a zero stays, for a reader who reads every cell, but steps back in grey. */
export function CountCell({ count }: { count: number }) {
	return (
		<TableCell numeric className={cn(count === 0 && "text-muted-foreground")}>
			{formatNumber(count)}
		</TableCell>
	);
}
