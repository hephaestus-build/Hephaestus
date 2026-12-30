import type { ReactNode } from "react";
import { Bar, BarChart, LabelList, Rectangle, ReferenceLine, XAxis, YAxis } from "recharts";

import { type ChartConfig, ChartContainer, ChartTooltip } from "@/components/ui/chart";
import { formatNumber } from "@/lib/numbers";

/**
 * Each bucket's count and the rest of the way to the top of the scale, stacked so every bucket
 * draws a full-height track — Recharts draws nothing, not even a background, for a zero.
 */
export function trackRows(
	rows: readonly { start: number; count: number | null }[],
): { start: number; count: number; rest: number; withheld: boolean }[] {
	const top = Math.max(1, ...rows.map((row) => row.count ?? 0));
	return rows.map(({ start, count }) =>
		// A withheld bucket draws no track, so it reads as a gap and never as zero.
		count === null
			? { start, count: 0, rest: 0, withheld: true }
			: { start, count, rest: top - count, withheld: false },
	);
}

/** Round only the top of a column. Shared by the summary and detail charts. */
const BAR_RADIUS: [number, number, number, number] = [4, 4, 0, 0];

/** The widest a column gets: past it, the band's leftover is air, not ink. */
const MAX_BAR_SIZE = 24;

/**
 * The faint full-height track behind every bucket's column, so an empty day reads as present and
 * zero, and the grid of days shows.
 */
const TRACK_FILL = "var(--color-muted)";

interface BarTooltipProps {
	/** Injected by Recharts. */
	active?: boolean;
	/** Injected by Recharts: the hovered bucket's values, and its row. */
	payload?: readonly { value?: unknown; payload?: unknown }[];
	/** Injected by Recharts: the hovered bucket's start, in milliseconds. */
	label?: unknown;
	/** What the number counts: "Merged", "Approved". */
	name: string;
	/** The bucket as the tooltip names it. */
	bucketLabel: (start: Date) => string;
	/** What stands for the number of a bucket whose row is marked withheld. */
	withheldLabel?: string;
}

/**
 * One bar's tooltip, value first — the reader already knows which series they pointed at and wants
 * the number — then what it counts and when.
 */
function BarTooltip({ active, payload, label, name, bucketLabel, withheldLabel }: BarTooltipProps) {
	const row: unknown = payload?.[0]?.payload;
	const withheld = typeof row === "object" && row !== null && Reflect.get(row, "withheld") === true;
	const value = withheld ? withheldLabel : payload?.[0]?.value;
	if (
		active !== true ||
		(typeof value !== "number" && typeof value !== "string") ||
		typeof label !== "number"
	) {
		return null;
	}
	return (
		<div className="grid gap-0.5 rounded-lg border bg-background px-2.5 py-1.5 text-xs shadow-lg">
			<span className="text-sm font-semibold text-foreground tabular-nums">{value}</span>
			<span className="text-muted-foreground">
				{name} · {bucketLabel(new Date(label))}
			</span>
		</div>
	);
}

interface PeakLabelProps {
	/** Injected by Recharts: the bar the label belongs to. */
	viewBox?: { x?: number; y?: number; width?: number };
	/** Injected by Recharts: the value, left out for every bar but the peak. */
	value?: unknown;
}

/** The peak's value on its cap, in the text colour; every other bar is given no value to write. */
function PeakLabel({ viewBox, value }: PeakLabelProps): ReactNode {
	if (typeof value !== "number" || viewBox === undefined) {
		return null;
	}
	const { x = 0, y = 0, width = 0 } = viewBox;
	return (
		<text
			x={x + width / 2}
			y={y - 4}
			textAnchor="middle"
			className="fill-foreground text-xs font-medium tabular-nums"
		>
			{value}
		</text>
	);
}

/** The value a bar's label writes: its count on the peak bucket, nothing on any other. */
function peakValue(
	rows: readonly { start: number; count: number }[],
): (entry: { payload?: unknown }) => number | undefined {
	const peak = peakIndex(rows.map((row) => row.count));
	const at = peak === undefined ? undefined : rows[peak];
	return (entry) => {
		const payload: unknown = entry.payload;
		const start: unknown =
			typeof payload === "object" && payload !== null ? Reflect.get(payload, "start") : undefined;
		return at !== undefined && start === at.start ? at.count : undefined;
	};
}

/** The first bucket with the most, or none when nothing happened: where the peak label goes. */
export function peakIndex(values: readonly number[]): number | undefined {
	const peak = Math.max(0, ...values);
	return peak === 0 ? undefined : values.indexOf(peak);
}

interface CountShapeProps {
	/** Injected by Recharts: the bar's box and paint, and the row it draws. */
	x?: number;
	y?: number;
	width?: number;
	height?: number;
	fill?: string;
	payload?: unknown;
}

/**
 * A count's column in its track: its data end rounded where it is the top of the track, square
 * where the rest of the track sits on it, so the two read as one column without a notch between.
 */
function CountShape({ x, y, width, height, fill, payload }: CountShapeProps) {
	const rest: unknown =
		typeof payload === "object" && payload !== null ? Reflect.get(payload, "rest") : 0;
	return (
		<Rectangle
			x={x}
			y={y}
			width={width}
			height={height}
			fill={fill}
			radius={rest === 0 ? BAR_RADIUS : 0}
		/>
	);
}

export interface CountPlotProps {
	rows: readonly { start: number; count: number | null }[];
	name: string;
	fill: string;
	withheldLabel: string;
	bucketLabel: (start: Date) => string;
}

export function CountPlot({ rows, name, fill, withheldLabel, bucketLabel }: CountPlotProps) {
	const tracked = trackRows(rows);
	const config = { count: { label: name, color: fill } } satisfies ChartConfig;
	return (
		<ChartContainer config={config} className="aspect-auto size-full">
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
						<BarTooltip name={name} withheldLabel={withheldLabel} bucketLabel={bucketLabel} />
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
	);
}

export interface SeriesPlotProps {
	rows: readonly { start: number; count: number }[];
	name: string;
	fill: string;
	/** The top of the scale. Rows that share it compare by height. */
	scaleMax: number;
	/** Draw the line at the top of the scale. */
	scaleLine: boolean;
	/** Write the top of the scale beside its line. */
	scaleLabel: boolean;
	bucketLabel: (start: Date) => string;
	/** Writes the dates under the columns. Without it the row has no dates. */
	dateTick?: (start: number, index: number) => string;
}

export function SeriesPlot({
	rows,
	name,
	fill,
	scaleMax,
	scaleLine,
	scaleLabel,
	bucketLabel,
	dateTick,
}: SeriesPlotProps) {
	const config = { count: { label: name, color: fill } } satisfies ChartConfig;
	return (
		<ChartContainer config={config} className="aspect-auto size-full">
			<BarChart
				data={[...rows]}
				margin={{ top: 8, right: 28, bottom: 0, left: 0 }}
				barCategoryGap="12%"
				accessibilityLayer={false}
			>
				<YAxis hide domain={[0, Math.max(scaleMax, 1)]} />
				<XAxis
					dataKey="start"
					hide={dateTick === undefined}
					tickLine={false}
					axisLine={false}
					tickMargin={6}
					minTickGap={24}
					tickFormatter={dateTick}
				/>
				<ReferenceLine y={0} stroke="var(--color-border)" />
				{scaleLine && (
					<ReferenceLine
						y={scaleMax}
						stroke="var(--color-border)"
						label={
							scaleLabel
								? {
										value: formatNumber(scaleMax),
										position: "right",
										className: "fill-muted-foreground text-xs tabular-nums",
									}
								: undefined
						}
					/>
				)}
				<ChartTooltip
					cursor={{ fill: "var(--color-muted)" }}
					content={<BarTooltip name={name} bucketLabel={bucketLabel} />}
				/>
				<Bar
					dataKey="count"
					fill={fill}
					radius={BAR_RADIUS}
					maxBarSize={MAX_BAR_SIZE}
					isAnimationActive={false}
				/>
			</BarChart>
		</ChartContainer>
	);
}
