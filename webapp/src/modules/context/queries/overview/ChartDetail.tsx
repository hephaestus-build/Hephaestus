import type { ReactElement, ReactNode } from "react";

import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { MarkLink } from "@/components/patterns/metrics/MarkLink";
import {
	type DateSpan,
	UTC_DAYS_NOTE,
	utcBucketLabel,
	utcStartLabel,
} from "@/components/patterns/metrics/time-buckets";
import { WaitingLanes } from "@/components/patterns/metrics/WaitingLanes";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { InlineLink } from "@/components/ui/inline-link";
import { LoadingRegion } from "@/components/ui/loading-region";
import { SegmentedControl, SegmentedControlItem } from "@/components/ui/segmented-control";
import { Skeleton } from "@/components/ui/skeleton";
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import { useWorkGlyph } from "@/domain/integrations/artwork";
import { byProvider } from "@/domain/integrations/registry";
import { LevelBlock } from "@/domain/items/levels/LevelBody";
import { useNow } from "@/lib/hooks/use-now";
import { formatNumber } from "@/lib/numbers";
import type { PanelState } from "@/lib/panel-state";
import { capitalise, lowerFirst } from "@/lib/text";
import { filtersOf, type WorkQuery } from "@/modules/context/queries/work/work-address";

import { cn } from "cn";
import {
	CHART_PERIODS,
	type ChartDetailChart,
	type ChartDetailData,
	type ChartPeriod,
	type ChartSeries,
	type ChartSource,
} from "./chart-detail";
import { OverviewFlows } from "./OverviewFlows";
import { OverviewReviewing } from "./OverviewReviewing";
import { Tool, YearOfType } from "./WorkOverview";

type MarkLinkOf = (patch: WorkQuery) => ReactElement | undefined;

export interface ChartDetailProps {
	state: PanelState<{ detail: ChartDetailData }>;
	/** The period of the detail. The host keeps it in the address of the drawer; the page keeps its own. */
	period?: ChartPeriod;
	/** Left out, the detail has no period switch. */
	onPeriodChange?: (period: ChartPeriod) => void;
	/** Where a mark or a row leads: the same detail, one step further into the work. */
	markLink?: MarkLinkOf;
	/** The work behind the chart, as the host lists it. */
	items?: ReactNode;
}

/**
 * The detail of one chart of the overview, as the body of its level in the drawer: the period
 * switch with the one line that its days are days in UTC, the chart large with the count of the period before, the work behind it and the tools that it comes from. A card and one mark of a card
 * open the same body with other data. A part without data is absent: it has no heading, no empty
 * state and no zero. No part scores or orders people.
 */
export function ChartDetail({ state, period, onPeriodChange, markLink, items }: ChartDetailProps) {
	const hasPeriodSwitch = period !== undefined && onPeriodChange !== undefined;
	// The calendar counts a year and has no switch, and its days are days in UTC too.
	const countsDays =
		hasPeriodSwitch || (state.status === "ready" && state.detail.chart?.form === "calendar");
	return (
		<>
			{countsDays && (
				<div className="flex flex-wrap items-center gap-x-3 gap-y-1">
					{hasPeriodSwitch && (
						<SegmentedControl<ChartPeriod>
							aria-label="Period"
							value={period}
							onValueChange={(next) => {
								if (next !== null) {
									onPeriodChange(next);
								}
							}}
						>
							{CHART_PERIODS.map(({ value, label }) => (
								<SegmentedControlItem key={value} value={value}>
									{label}
								</SegmentedControlItem>
							))}
						</SegmentedControl>
					)}
					<p className="text-xs text-muted-foreground">{UTC_DAYS_NOTE}</p>
				</div>
			)}
			{state.status === "error" && (
				<QueryErrorAlert
					title="We could not load the chart"
					error={state.error}
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			)}
			{state.status === "loading" && (
				<LoadingRegion label="Loading the chart…">
					<div className="space-y-4">
						<Skeleton className="h-12 w-40" />
						<Skeleton className="h-40 w-full" />
						<Skeleton className="h-24 w-full" />
					</div>
				</LoadingRegion>
			)}
			{state.status === "ready" && (
				<>
					{state.detail.chart !== undefined && (
						<LevelBlock>
							<Chart chart={state.detail.chart} period={state.detail.period} markLink={markLink} />
						</LevelBlock>
					)}
					{items}
					{state.detail.sources !== undefined && state.detail.sources.length > 0 && (
						<Sources sources={state.detail.sources} />
					)}
				</>
			)}
		</>
	);
}

interface ChartProps extends Pick<ChartDetailProps, "markLink"> {
	chart: ChartDetailChart;
	period: ChartDetailData["period"];
}

function Chart({ chart, period, markLink }: ChartProps): ReactNode {
	switch (chart.form) {
		case "bars": {
			return <SeriesByTool series={chart.series} period={period} markLink={markLink} />;
		}
		case "lanes": {
			return (
				<div className="space-y-6">
					{chart.types.map((type) => (
						<Section key={type.key} size="sm" level={4} title={type.title}>
							<WaitingLanes
								label={`Open ${lowerFirst(type.title)}`}
								lanes={type.lanes}
								axisLabel={type.axis}
								laneLink={
									type.lanes.length > 1
										? (lane) =>
												markLink?.(
													filtersOf(type.lanes.find(({ key }) => key === lane.key)?.query ?? ""),
												)
										: undefined
								}
							/>
						</Section>
					))}
				</div>
			);
		}
		case "steps": {
			return (
				<OverviewFlows flows={chart.flows} listLink={(query) => markLink?.(filtersOf(query))} />
			);
		}
		case "share": {
			return (
				<div className="space-y-6">
					{chart.reviewing.map((entry) => (
						<div key={entry.key} className="space-y-2">
							<Tool provider={entry.provider} />
							<OverviewReviewing
								reviewing={entry}
								listLink={(query) => markLink?.(filtersOf(query))}
							/>
						</div>
					))}
				</div>
			);
		}
		case "calendar": {
			return (
				<div className="space-y-6">
					{chart.years.map((year) => (
						<div key={year.key} className="min-w-0 space-y-2">
							<YearOfType
								year={year}
								weekLink={(week) =>
									markLink?.({
										type: [year.key],
										from: utcDay(week.getTime()),
										to: utcDay(week.getTime() + WEEK_MS),
									})
								}
							/>
						</div>
					))}
				</div>
			);
		}
	}
}

const WEEK_MS = 7 * 24 * 3_600_000;
const utcDay = (ms: number) => new Date(ms).toISOString().slice(0, 10);

interface SeriesProps {
	period: ChartDetailData["period"];
	markLink: MarkLinkOf | undefined;
}

/** One chart per count, under its tool. The charts never share a scale: they count different things. */
function SeriesByTool({
	series,
	period,
	markLink,
}: SeriesProps & { series: readonly ChartSeries[] }) {
	const tools = [...new Set(series.map(({ provider }) => provider))];
	const alone = series.length === 1;
	return (
		<div className="space-y-6">
			{tools.map((provider) => (
				<div key={provider} className="space-y-4">
					{!alone && <Tool provider={provider} />}
					{series
						.filter((one) => one.provider === provider)
						.map((one) => (
							<Series
								key={one.key}
								series={one}
								alone={alone}
								period={period}
								markLink={markLink}
							/>
						))}
				</div>
			))}
		</div>
	);
}

function Series({
	series,
	alone,
	period,
	markLink,
}: SeriesProps & { series: ChartSeries; alone: boolean }) {
	const Icon = useWorkGlyph(series.kind, series.provider);
	const before = series.previous === series.total ? undefined : series.previous;
	return (
		<div className="space-y-2">
			<p className="flex items-center gap-1.5 text-sm font-medium">
				<Icon aria-hidden className="size-4 shrink-0 text-muted-foreground" />
				<InlineLink
					tone="inherit"
					render={series.patch === undefined ? undefined : markLink?.(series.patch)}
				>
					{series.label}
				</InlineLink>
			</p>
			<dl className="flex flex-wrap gap-x-8 gap-y-2">
				<Figure term={period.label} value={series.total} />
				{before !== undefined && <Figure term={period.previous} value={before} before />}
			</dl>
			<Bars series={series} span={period.span} tall={alone} markLink={markLink} />
			{alone && <BucketTable series={series} span={period.span} markLink={markLink} />}
		</div>
	);
}

function Figure({
	term,
	value,
	before = false,
}: {
	term: string;
	value: number;
	before?: boolean;
}) {
	return (
		<div>
			<dt className="text-xs text-muted-foreground">{term}</dt>
			<dd
				className={cn(
					"text-2xl leading-none type-display tabular-nums",
					before && "text-muted-foreground",
				)}
			>
				{formatNumber(value)}
			</dd>
		</div>
	);
}

interface BarsProps {
	series: ChartSeries;
	span: DateSpan | undefined;
	markLink: MarkLinkOf | undefined;
}

const bucketName = (series: ChartSeries, start: number, span: DateSpan | undefined) =>
	capitalise(utcBucketLabel(new Date(start), series.bucket, span));

/**
 * The count per day or week as bars from zero. A bar is a mark that opens its own days. A line on
 * the floor is a bucket with none. The marks stay out of the Tab order: the table under a single chart gives the same destinations as rows.
 */
function Bars({ series, span, tall, markLink }: BarsProps & { tall: boolean }) {
	const nowMs = useNow();
	const peak = Math.max(0, ...series.buckets.map(({ count }) => count));
	const peakAt = series.buckets.findIndex(({ count }) => count === peak);
	const first = series.buckets.at(0);
	const last = series.buckets.at(-1);
	return (
		<div aria-hidden className="space-y-1">
			<div className={cn("flex items-end gap-0.5 pt-5", tall ? "h-44" : "h-20")}>
				{series.buckets.map((bucket, index) => {
					const { count } = bucket;
					return (
						<MarkLink
							key={bucket.start}
							link={count > 0 ? markLink?.(bucket.patch) : undefined}
							label={`${bucketName(series, bucket.start, span)}: ${formatNumber(count)}`}
							className="group relative h-full min-w-0 flex-1"
						>
							{count > 0 && index === peakAt && (
								<span
									className="absolute bottom-(--bar) left-1/2 -translate-x-1/2 pb-0.5 text-xs text-muted-foreground tabular-nums"
									style={{ "--bar": `${(count / peak) * 100}%` }}
								>
									{formatNumber(count)}
								</span>
							)}
							<span
								className={cn(
									"absolute inset-x-0 bottom-0",
									count > 0
										? "h-(--bar) min-h-0.5 rounded-t-sm bg-chart-3 group-hover:bg-highlight"
										: "h-px bg-border",
								)}
								style={{ "--bar": `${peak === 0 ? 0 : (count / peak) * 100}%` }}
							/>
						</MarkLink>
					);
				})}
			</div>
			{first !== undefined && last !== undefined && (
				<div className="flex justify-between text-xs text-muted-foreground">
					<span>{utcStartLabel(new Date(first.start), series.bucket, nowMs)}</span>
					<span>{utcStartLabel(new Date(last.start), series.bucket, nowMs)}</span>
				</div>
			)}
		</div>
	);
}

/** Every bar of the chart as a row, for a reader who does not use the picture. */
function BucketTable({ series, span, markLink }: BarsProps) {
	return (
		<Collapsible>
			<CollapsibleSummary>Show as table</CollapsibleSummary>
			<CollapsibleContent>
				<Table aria-label={series.label}>
					<TableHeader>
						<TableRow variant="static">
							<TableHead>{capitalise(series.bucket.toLowerCase())}</TableHead>
							<TableHead numeric>{series.label}</TableHead>
						</TableRow>
					</TableHeader>
					<TableBody>
						{series.buckets.map((bucket) => (
							<TableRow key={bucket.start} variant="static">
								<TableCell>{bucketName(series, bucket.start, span)}</TableCell>
								<TableCell numeric>
									<InlineLink
										tone="inherit"
										render={bucket.count > 0 ? markLink?.(bucket.patch) : undefined}
									>
										{formatNumber(bucket.count)}
									</InlineLink>
								</TableCell>
							</TableRow>
						))}
					</TableBody>
				</Table>
			</CollapsibleContent>
		</Collapsible>
	);
}

/** The tools that the numbers come from, each with its last update. */
function Sources({ sources }: { sources: readonly ChartSource[] }) {
	return (
		<LevelBlock title="Data from">
			<ul className="divide-y text-sm">
				{sources.map((source) => (
					<Source key={source.provider} source={source} />
				))}
			</ul>
		</LevelBlock>
	);
}

function Source({ source }: { source: ChartSource }) {
	const Icon = useWorkGlyph("tool", source.provider);
	return (
		<li className="flex min-h-10 flex-wrap items-center justify-between gap-x-3 gap-y-1 py-1.5">
			<span className="flex min-w-0 items-center gap-1.5 font-medium">
				<Icon aria-hidden className="size-4 shrink-0" />
				{byProvider.get(source.provider)?.name ?? source.provider}
			</span>
			{source.updatedAt !== undefined && (
				<span className="shrink-0 text-muted-foreground">
					Updated <RelativeTime value={source.updatedAt} />
				</span>
			)}
		</li>
	);
}
