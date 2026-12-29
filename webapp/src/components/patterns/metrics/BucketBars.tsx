import { useState, type ReactElement, type ReactNode } from "react";

import { cn } from "cn";

import type { TimeBucketSize } from "@/api/types.gen";
import { statusToneClass, type BadgeVariant } from "@/components/patterns/status/status-def";
import { Slider, SliderControl, SliderThumb, SliderTrack } from "@/components/ui/slider";
import { Toolbar, ToolbarLink } from "@/components/ui/toolbar";
import { useNow } from "@/hooks/use-now";
import { DATE_LOCALE, formatUtcShortDay } from "@/lib/dates";

import { Hatch, peakIndex, trackRows } from "./bar-chart";
import { type DateSpan, utcBucketWindow, utcBucketLabel, utcStartLabel } from "./time-buckets";

const weekday = new Intl.DateTimeFormat(DATE_LOCALE, { weekday: "short", timeZone: "UTC" });

const chartHeights = {
	large: "h-52 pointer-coarse:data-horizontal:h-52",
	regular: "h-16 pointer-coarse:data-horizontal:h-16",
};

export interface BucketBarsProps {
	/** The tallest count across related charts. All those charts must cover the same intervals. */
	scaleMax?: number;
	large?: boolean;
	/**
	 * One count per bucket, oldest first, each keyed by its start in milliseconds; `null` for a
	 * count the server withholds.
	 */
	rows: readonly {
		start: number;
		count: number | null;
		detail?: ReactNode;
		summary?: string;
		/** Bottom to top in legend order. A partial breakdown falls back to the total. */
		segments?: readonly { key: string; count: number; tone?: BadgeVariant; fill?: string }[];
	}[];
	/** Each link opens the records for the exact interval shown. */
	linkFor?: (start: number) => ReactElement;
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
	/** What an earlier count is, where it is not the same position in the period before. */
	previousLabel?: string;
	/** False where a figure beside the chart already gives the only count. */
	showPeak?: boolean;
	showAxis?: boolean;
	/** Inspect a date by keyboard or touch without setting a page filter. */
	inspectable?: boolean;
	formatValue?: (value: number) => string;
	selected?: number;
	onSelect?: (start: number) => void;
}

/** The one number on the bars, which gives them their scale. */
function PeakLabel({
	at,
	top,
	intervals,
	value,
}: {
	/** Absent when every count is zero. */
	at: number | undefined;
	top: number;
	intervals: number;
	value: string;
}) {
	return (
		at !== undefined && (
			<span
				data-slot="peak-label"
				className="pointer-events-none absolute top-(--peak-top) left-(--peak-left) translate-x-(--peak-offset) text-xs font-medium whitespace-nowrap text-foreground tabular-nums"
				style={{
					"--peak-top": `calc((100% - var(--spacing) * 4) * ${top})`,
					"--peak-left": "calc(var(--peak-position) * 100%)",
					"--peak-position": String((at + 0.5) / intervals),
					"--peak-offset":
						"clamp(-100cqw * var(--peak-position), -50%, 100cqw * (1 - var(--peak-position)) - 100%)",
				}}
			>
				{value}
			</span>
		)
	);
}

/** A span that ends before today, a custom range, names its last day instead of "Today". */
function lastDayLabel(span: DateSpan | undefined, nowMs: number) {
	const today = new Date(nowMs).setUTCHours(0, 0, 0, 0);
	return span !== undefined && span.to.getTime() <= today
		? formatUtcShortDay(new Date(span.to.getTime() - 1))
		: "Today";
}

/**
 * Show a single count over UTC days, weeks or months in a stat tile.
 * A track without a bar means zero. A gap means the count was withheld.
 * Provide a text summary alongside the chart for readers who cannot see the bars.
 */
export function BucketBars({
	rows,
	linkFor,
	bucket,
	span,
	name,
	fill,
	previous,
	previousLabel = "Previous period",
	showPeak,
	scaleMax,
	large = false,
	showAxis = true,
	inspectable = false,
	formatValue = String,
	selected,
	onSelect,
	withheldLabel = "Count withheld",
}: BucketBarsProps) {
	const nowMs = useNow();
	const [hovered, setHovered] = useState<number>();
	const [cursor, setCursor] = useState<number>();
	const [focused, setFocused] = useState(false);
	const position = inspectable
		? Math.min(cursor ?? rows.length - 1, rows.length - 1)
		: rows.findIndex(({ start }) => start === selected);
	const inspected = hovered ?? (focused && inspectable ? rows[position]?.start : undefined);
	const marked = inspected ?? selected;
	const tracked = trackRows(rows);
	const peak = Math.max(0, ...tracked.map(({ count }) => count));
	const scale = Math.max(scaleMax ?? 0, peak, ...(previous?.map((count) => count ?? 0) ?? [])) || 1;
	const peakAt = peakIndex(tracked.map(({ count }) => count));
	const height = (count: number) => `${(count / scale) * 100}%`;
	const shown = rows.findIndex(({ start }) => start === inspected);
	const detail = rows[shown];
	const earlier = previous?.[shown];
	const first = rows.at(0);
	const lastDay = lastDayLabel(span, nowMs);
	const description = (row: BucketBarsProps["rows"][number]) =>
		[
			`${name} · ${utcBucketLabel(new Date(row.start), bucket, span)}`,
			row.count === null ? withheldLabel : formatValue(row.count),
			row.summary,
		]
			.filter(Boolean)
			.join(", ");
	const heightClass = chartHeights[large ? "large" : "regular"];
	const chart = (
		<div
			aria-hidden
			data-slot="chart"
			className={cn("@container relative flex w-full pt-4", heightClass)}
			onPointerLeave={() => setHovered(undefined)}
		>
			{rows.map(({ start, count, segments }, index) => {
				const prior = previous?.[index];
				const color = start === marked ? "var(--color-foreground)" : fill;
				const stack =
					segments &&
					segments.every((s) => s.count >= 0) &&
					segments.reduce((n, s) => n + s.count, 0) === count
						? segments
						: undefined;
				return (
					<div
						key={start}
						className="flex min-w-0 flex-1 items-end justify-center"
						onPointerEnter={() => setHovered(start)}
					>
						<div
							data-slot={count === null ? undefined : "bucket-track"}
							className={cn(
								"relative h-full w-4/5 max-w-6 rounded-t-sm",
								start === marked && "outline-1 outline-offset-1 outline-foreground",
								count !== null && "bg-muted",
							)}
						>
							{count !== null && (
								<div
									className="absolute bottom-0 left-0 h-(--bar-height) w-full overflow-hidden rounded-t-sm bg-(--bar-color) motion-safe:transition-colors motion-safe:duration-150"
									style={{
										"--bar-height": height(count),
										"--bar-color": stack ? "transparent" : color,
									}}
								>
									{stack && count > 0 && (
										<div className="flex h-full flex-col-reverse">
											{stack.map(
												({ key, count: amount, tone, fill: segmentFill }) =>
													amount > 0 && (
														<span
															key={key}
															data-slot="bar-segment"
															data-outcome={key}
															className={cn(
																"relative h-(--share) shrink-0 bg-current",
																segmentFill !== undefined && "text-(--segment-fill)",
																tone && statusToneClass(tone),
																tone === "outline" && "opacity-55",
															)}
															style={{
																"--segment-fill": segmentFill,
																"--share": `${(100 * amount) / count}%`,
															}}
														>
															{(tone === "destructive" || tone === "warning") && (
																<span className="text-background">
																	<Hatch />
																</span>
															)}
														</span>
													),
											)}
										</div>
									)}
								</div>
							)}
							{prior != null && prior > 0 && (
								<div
									data-slot="previous-count"
									className={cn(
										"absolute bottom-(--bar-height) left-0 h-px w-full bg-muted-foreground/70 ring-1 ring-background/70",
										start !== selected && !inspectable && "max-sm:hidden",
									)}
									style={{ "--bar-height": height(prior) }}
								/>
							)}
						</div>
					</div>
				);
			})}
			<PeakLabel
				at={showPeak === false ? undefined : peakAt}
				top={1 - peak / scale}
				intervals={rows.length}
				value={formatValue(peak)}
			/>
			{detail !== undefined && (
				<div
					className="pointer-events-none absolute bottom-full left-(--tooltip-left) z-10 grid w-max max-w-[min(18rem,100%)] -translate-x-1/2 gap-0.5 rounded-lg border bg-background px-2.5 py-1.5 text-xs shadow-lg"
					style={{
						"--tooltip-left": `clamp(min(9rem, 50%), ${((shown + 0.5) / rows.length) * 100}%, max(calc(100% - 9rem), 50%))`,
					}}
				>
					<span className="text-sm font-semibold tabular-nums">
						{detail.count === null ? withheldLabel : formatValue(detail.count)}
					</span>
					<span className="text-muted-foreground">
						{name} · {utcBucketLabel(new Date(detail.start), bucket, span)}
					</span>
					{detail.detail}
					{earlier != null && (
						<span className="text-muted-foreground">
							{previousLabel}: {formatValue(earlier)}
						</span>
					)}
				</div>
			)}
		</div>
	);

	return (
		<div className="min-w-0 space-y-1 has-[:focus-visible]:outline-2 has-[:focus-visible]:outline-offset-4 has-[:focus-visible]:outline-ring">
			{linkFor && (
				<div className="relative">
					{chart}
					<div className="absolute inset-0 flex" onPointerLeave={() => setHovered(undefined)}>
						<Toolbar variant="bare" loop={false} aria-label={`${name} by date`}>
							{rows.map((row, index) => (
								<ToolbarLink
									key={row.start}
									className="min-w-0 flex-1"
									render={linkFor(row.start)}
									aria-label={description(row)}
									onPointerEnter={() => setHovered(row.start)}
									onFocus={() => {
										setHovered(undefined);
										setCursor(index);
										setFocused(true);
									}}
									onBlur={() => {
										setCursor(undefined);
										setFocused(false);
									}}
								/>
							))}
						</Toolbar>
					</div>
				</div>
			)}
			{!linkFor &&
				((inspectable || onSelect) && position !== -1 && rows.length > 1 ? (
					<Slider<number>
						min={0}
						max={rows.length - 1}
						value={position}
						thumbAlignment="center"
						onFocus={() => setFocused(true)}
						onBlur={() => {
							setFocused(false);
							setCursor(undefined);
						}}
						format={(index) => {
							const row = rows[index];
							return row ? description(row) : "";
						}}
						onValueChange={(index) => {
							const row = rows[index];
							if (row) {
								if (inspectable) {
									setHovered(undefined);
									setCursor(index);
									setFocused(true);
								}
								onSelect?.(row.start);
							}
						}}
					>
						<SliderControl className={heightClass}>
							{chart}
							<div
								className="pointer-events-none absolute inset-x-(--inset) overflow-clip opacity-0"
								style={{ "--inset": `${50 / rows.length}%` }}
							>
								<SliderTrack>
									<SliderThumb aria-label={`Date for ${name.toLowerCase()}`} />
								</SliderTrack>
							</div>
						</SliderControl>
					</Slider>
				) : (
					chart
				))}
			{showAxis && first !== undefined && (
				<div aria-hidden className="flex justify-between text-xs text-muted-foreground">
					{inspectable && bucket === "DAY" && (rows.length === 7 || rows.length === 1) ? (
						rows.map((row) => (
							<span className="min-w-0 flex-1 text-center" key={row.start}>
								{rows.length === 1 ? lastDay : weekday.format(row.start)}
							</span>
						))
					) : (
						<>
							<span>
								{utcStartLabel(
									utcBucketWindow(new Date(first.start), bucket, span).from,
									bucket,
									nowMs,
								)}
							</span>
							{!inspectable && <span>UTC {bucket.toLowerCase()}s</span>}
							<span>{lastDay}</span>
						</>
					)}
				</div>
			)}
			{rows.some((row) => row.count === null) && (
				<p className="text-xs text-muted-foreground">Gaps: {withheldLabel}</p>
			)}
		</div>
	);
}
