import { useState } from "react";

import { cn } from "cn";

import type { TimeBucketSize } from "@/api/types.gen";
import { useNow } from "@/hooks/use-now";
import { formatUtcShortDay } from "@/lib/dates";

import { peakIndex, trackRows } from "./bar-chart";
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
	const [hovered, setHovered] = useState<number>();
	const tracked = trackRows(rows);
	const peak = Math.max(0, ...tracked.map(({ count }) => count));
	const scale = Math.max(1, peak, ...(previous?.map((count) => count ?? 0) ?? []));
	const peakAt = peakIndex(tracked.map(({ count }) => count));
	const height = (count: number) => `${(count / scale) * 100}%`;
	const shown = rows.findIndex(({ start }) => start === hovered);
	const detail = rows[shown];
	const earlier = previous?.[shown];
	const first = rows.at(0);
	const today = new Date(nowMs).setUTCHours(0, 0, 0, 0);
	// A span that ends before today, a custom range, names its last day instead of "Today".
	let lastDay = "Today";
	if (span !== undefined && span.to.getTime() <= today) {
		const end = new Date(span.to.getTime() - 1);
		lastDay = formatUtcShortDay(end);
	}
	return (
		<div aria-hidden className="space-y-1">
			<div
				data-slot="chart"
				className="relative flex h-16 px-1 pt-4"
				onPointerLeave={() => setHovered(undefined)}
			>
				{rows.map(({ start, count }, index) => {
					const prior = previous?.[index];
					return (
						<div
							key={start}
							className={cn(
								"flex min-w-0 flex-1 items-end justify-center",
								onSelect && "cursor-pointer",
							)}
							onPointerEnter={() => setHovered(start)}
							onPointerUp={onSelect && (() => onSelect(start))}
						>
							<div
								data-slot={count === null ? undefined : "bucket-track"}
								className={cn(
									"relative h-full w-4/5 max-w-6 rounded-t",
									count !== null && "bg-muted",
								)}
							>
								{count !== null && (
									<div
										className={cn(
											"absolute bottom-0 left-0 h-(--bar-height) rounded-t bg-(--bar-color)",
											previous === undefined ? "w-full" : "w-1/2",
										)}
										style={{
											"--bar-height": height(count),
											"--bar-color": start === selected ? "var(--color-foreground)" : fill,
										}}
									>
										{index === peakAt && (
											<span
												data-slot="peak-label"
												className="absolute bottom-full left-1/2 -translate-x-1/2 text-xs font-medium whitespace-nowrap text-foreground tabular-nums"
											>
												{count}
											</span>
										)}
									</div>
								)}
								{prior != null && prior > 0 && (
									<div
										className="absolute right-0 bottom-0 h-(--bar-height) w-1/2 rounded-t border border-muted-foreground"
										style={{ "--bar-height": height(prior) }}
									/>
								)}
							</div>
						</div>
					);
				})}
				{detail !== undefined && (
					<div
						className="pointer-events-none absolute bottom-4 left-(--tooltip-left) z-10 grid w-max max-w-full -translate-x-1/2 gap-0.5 rounded-lg border bg-background px-2.5 py-1.5 text-xs shadow-lg"
						style={{
							"--tooltip-left": `clamp(min(5rem, 50%), ${((shown + 0.5) / rows.length) * 100}%, max(calc(100% - 5rem), 50%))`,
						}}
					>
						<span className="text-sm font-semibold tabular-nums">
							{detail.count ?? withheldLabel}
						</span>
						<span className="text-muted-foreground">
							{name} · {utcBucketLabel(new Date(detail.start), bucket, span)}
						</span>
						{earlier != null && (
							<span className="text-muted-foreground">Previous period: {earlier}</span>
						)}
					</div>
				)}
			</div>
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
