import { type ReactNode, useId } from "react";
import { Bar, BarChart, ReferenceLine, XAxis, YAxis } from "recharts";
import { BucketBars } from "@/components/patterns/metrics/BucketBars";
import {
	type DateSpan,
	utcBucketLabel,
	utcStartLabel,
} from "@/components/patterns/metrics/time-buckets";
import { LoadingRegion } from "@/components/ui/loading-region";
import { count as describeCount } from "@/integrations/items/phrasing";
import type { Interval } from "./activity-action-chart";
import { useActivityGrammar } from "./activity-grammar";

import { cn } from "cn";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { type ChartConfig, ChartContainer, ChartTooltip } from "@/components/ui/chart";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { Skeleton } from "@/components/ui/skeleton";
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import { useNow } from "@/hooks/use-now";
import { formatUtcShortDay } from "@/lib/dates";
import { formatNumber } from "@/lib/numbers";
import { capitalise, hasText } from "@/lib/text";

import { BAR_RADIUS, BarTooltip, MAX_BAR_SIZE } from "@/components/patterns/metrics/bar-chart";
import { averagePerBucket, busiestWeek, countedWeeksSummary } from "./activity-buckets";
import type { ActivityCategoryChart, ActivityCategoryChartState } from "./activity-category-chart";
import { activityCategory, activityKind, type ActivityCategoryDef } from "./activity-kind-defs";
import { ACTIVITY_TONES } from "./activity-tones";

export interface ActivityTrendChartProps {
	state: ActivityCategoryChartState;
}

/**
 * A category over the range, grown out of its tile: its figures first — the total, the average per
 * bucket, the busiest bucket and the change on the period before — then one small chart per kind,
 * each a single series on a scale shared by every row, since they count the
 * same unit. Small multiples rather than stacks or groups: kinds in one bar hide each other's
 * shape, grouped bars for thirty days are too thin to read, and separate rows are legible
 * without distinguishing colours. Every value is
 * also in the table under the charts, which is the path that needs no pointer.
 */
export function ActivityTrendChart({ state }: ActivityTrendChartProps) {
	const grammar = useActivityGrammar();

	if (state.status === "error") {
		return (
			<QueryErrorAlert
				error={state.error}
				title="We could not load the chart"
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	}
	if (state.status === "loading") {
		return (
			<LoadingRegion label="Loading the chart…">
				<div className="space-y-4">
					<Skeleton className="h-12 w-full" />
					<Skeleton className="h-48 w-full" />
				</div>
			</LoadingRegion>
		);
	}
	const { chart } = state;
	const span = state.stale ? undefined : state.span;
	const previous = state.stale ? undefined : state.previous;
	const def: ActivityCategoryDef = activityCategory(chart.category, grammar);
	return (
		<TrendPlot
			chart={{ ...chart, buckets: chart.weeks }}
			interval="WEEK"
			def={def}
			stale={state.stale}
			span={span}
			previous={previous}
			term={
				grammar.adapter
					? capitalise(def.headline.noun.many)
					: capitalise(def.headline.qualifier ?? "total")
			}
		/>
	);
}

type TrendChart = Omit<ActivityCategoryChart, "weeks"> & {
	buckets: ActivityCategoryChart["weeks"];
};

export function TrendPlot({
	chart,
	interval,
	def,
	span,
	previous,
	stale,
	term,
	withHeadline = false,
	info,
}: {
	chart: TrendChart;
	interval: Interval;
	def: ActivityCategoryDef;
	span: DateSpan | undefined;
	previous?: { total: number; name: string };
	stale: boolean;
	term: string;
	withHeadline?: boolean;
	info?: ReactNode;
}) {
	const nowMs = useNow();
	const summaryId = useId();
	const unit = interval.toLowerCase();
	const showHeadline = withHeadline && chart.total > 0;
	const summary =
		interval === "DAY"
			? describeCount(chart.total, def.headline.noun)
			: countedWeeksSummary(chart.total, chart.buckets, span, def.headline.noun);
	const headline = chart.total;
	const busiest = busiestWeek(chart.buckets);
	const difference = previous && headline - previous.total;
	const scaleMax = Math.max(
		0,
		...chart.buckets.flatMap((week) => week.kinds.map(({ count }) => count)),
	);
	const plottedKinds = chart.kinds
		.filter(({ kind }) =>
			chart.buckets.some((week) =>
				week.kinds.some((value) => value.kind === kind && value.count !== 0),
			),
		)
		.map(({ kind }) => kind);
	const lastPlottedKind = plottedKinds.at(-1);
	const label = (start: Date) => capitalise(utcBucketLabel(start, interval, span));
	return (
		<div aria-busy={stale || undefined} className="space-y-5" data-stale={stale}>
			<dl className="grid grid-cols-2 gap-x-6 gap-y-3 sm:grid-cols-4">
				<Figure term={term} value={formatNumber(headline)} info={info} />
				<Figure
					term={`Average per ${unit}`}
					value={averagePerBucket(headline, chart.buckets.length)}
				/>
				{busiest && (
					<Figure
						term={`Busiest ${unit}`}
						value={formatNumber(busiest.count)}
						note={label(busiest.week.start)}
					/>
				)}
				{previous && difference !== undefined && (
					<Figure term={`vs ${previous.name}`} value={signed(difference)} />
				)}
			</dl>
			<figure aria-labelledby={summaryId} className="@container">
				<div className={cn("grid items-start gap-4", showHeadline && "@2xl:grid-cols-[1fr_2fr]")}>
					{showHeadline && (
						<BucketBars
							rows={chart.buckets.map(({ start, count }) => ({ start: start.getTime(), count }))}
							bucket={interval}
							span={span}
							name={term}
							fill={def.fill}
						/>
					)}
					<div className="min-w-0 space-y-2">
						{!showHeadline && (
							<p className="text-xs text-muted-foreground">{capitalise(unit)}s use UTC.</p>
						)}
						<ul className="space-y-2">
							{chart.kinds.map((series) => (
								<KindRow
									key={series.kind}
									series={series}
									buckets={chart.buckets}
									interval={interval}
									scaleMax={scaleMax}
									label={label}
									plot={plottedKinds.includes(series.kind)}
									nowMs={nowMs}
									last={series.kind === lastPlottedKind}
								/>
							))}
						</ul>
						{plottedKinds.length === 0 && (
							<EmptyState variant="plain" title="None in this period" />
						)}
					</div>
				</div>
				<figcaption id={summaryId} className="sr-only">
					{summary}
				</figcaption>
			</figure>
			<BucketTable def={def} chart={chart} span={span} interval={interval} />
		</div>
	);
}

/** "+4", "−2", "0": a change as a figure writes it, with a true minus sign. */
export function signed(difference: number): string {
	if (difference === 0) {
		return "0";
	}
	return difference > 0 ? `+${formatNumber(difference)}` : `−${formatNumber(-difference)}`;
}

/** One figure: what it is, muted, over its value, strong. */
function Figure({
	term,
	value,
	note,
	info,
}: {
	term: string;
	value: string;
	note?: string;
	info?: ReactNode;
}) {
	return (
		<div className="min-w-0 space-y-0.5">
			<dt className="text-xs text-muted-foreground">{term}</dt>
			<dd className="text-lg font-semibold text-foreground">
				{value}
				{info}
				{note !== undefined && (
					<span className="ml-1.5 text-xs font-normal text-muted-foreground">
						<span className="sr-only"> in </span>
						{note}
					</span>
				)}
			</dd>
		</div>
	);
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
	series: ActivityCategoryChart["kinds"][number];
	buckets: TrendChart["buckets"];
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
	const config = { count: { label: name, color: fill } } satisfies ChartConfig;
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
				<ChartContainer
					config={config}
					className={cn(
						"aspect-auto w-full",
						ink,
						HEIGHTS[dense ? "dense" : "roomy"][last ? 1 : 0],
					)}
					aria-hidden
				>
					<BarChart
						data={[...rows]}
						margin={{ top: 8, right: 28, bottom: 0, left: 0 }}
						barCategoryGap="12%"
						accessibilityLayer={false}
					>
						<YAxis hide domain={[0, Math.max(scaleMax, 1)]} />
						<XAxis
							dataKey="start"
							hide={!last}
							tickLine={false}
							axisLine={false}
							tickMargin={6}
							minTickGap={24}
							tickFormatter={(start: number, index: number) =>
								// The first tick carries the year when it is not this one, so a year of months
								// never reads "Sep" … "Sep".
								index === 0
									? utcStartLabel(new Date(start), interval, nowMs)
									: formatUtcShortDay(new Date(start))
							}
						/>
						<ReferenceLine y={0} stroke="var(--color-border)" />
						{scaleMax > 0 && total > 0 && (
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
							content={<BarTooltip name={name} bucketLabel={label} />}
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
			)}
		</li>
	);
}

/** A row's height without and with the dates under it. */
const HEIGHTS = { roomy: ["h-10", "h-18"], dense: ["h-8", "h-16"] } as const;

/**
 * The charts as a table, one row per bucket and one column per kind — and the headline's own column
 * where it is not one of the kinds — for a reader who cannot or would rather not point at bars.
 */
function BucketTable({
	interval,
	def,
	chart,
	span,
}: {
	def: ActivityCategoryDef;
	chart: TrendChart;
	interval: Interval;
	span: DateSpan | undefined;
}) {
	const grammar = useActivityGrammar();
	const unit = interval.toLowerCase();
	return (
		<Collapsible>
			<CollapsibleSummary>Show as table</CollapsibleSummary>
			<CollapsibleContent className="pt-2">
				<Table bordered aria-label={`${def.label} by ${unit}`}>
					<TableHeader>
						<TableRow variant="static">
							<TableHead pinned>
								<span className="block min-w-28 wrap-anywhere whitespace-normal">
									{capitalise(unit)}
								</span>
							</TableHead>
							{chart.kinds.map(({ kind }) => (
								<TableHead key={kind} numeric>
									{activityKind(kind, grammar).label}
								</TableHead>
							))}
							{hasText(def.headline.column) && <TableHead numeric>{def.headline.column}</TableHead>}
						</TableRow>
					</TableHeader>
					<TableBody>
						{chart.buckets.map((week) => (
							<TableRow key={week.start.getTime()} variant="static">
								<TableCell pinned>
									<span className="block min-w-28 wrap-anywhere whitespace-normal">
										{capitalise(utcBucketLabel(week.start, interval, span))}
									</span>
								</TableCell>
								{week.kinds.map(({ kind, count }) => (
									<CountCell key={kind} count={count} />
								))}
								{hasText(def.headline.column) && <CountCell count={week.count} />}
							</TableRow>
						))}
					</TableBody>
				</Table>
			</CollapsibleContent>
		</Collapsible>
	);
}

/** A count in the table: a zero stays, for a reader who reads every cell, but steps back in grey. */
export function CountCell({ count }: { count: number }) {
	return (
		<TableCell numeric className={cn(count === 0 && "text-muted-foreground")}>
			{formatNumber(count)}
		</TableCell>
	);
}
