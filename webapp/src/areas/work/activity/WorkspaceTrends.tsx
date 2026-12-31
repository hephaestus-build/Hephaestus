import { millisecondsInDay } from "date-fns/constants";
import { ChevronRightIcon } from "lucide-react";
import { useId, useState } from "react";
import { InfoTip } from "@/components/patterns/content/InfoTip";
import { type DateSpan, utcBucketLabel } from "@/components/patterns/metrics/time-buckets";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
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
import { useNow } from "@/hooks/use-now";
import { count as describeCount } from "@/integrations/items/phrasing";
import { formatNumber } from "@/lib/numbers";
import { capitalise, hasText } from "@/lib/text";
import {
	actionChart,
	actionTotal,
	type ActionSeries,
	type Interval,
} from "./activity-action-chart";
import {
	averagePerBucket,
	busiestWeek,
	countedWeeksSummary,
	type PreviousPeriod,
} from "./activity-buckets";
import { useActivityGrammar } from "./activity-grammar";
import {
	activityCategory,
	activityKind,
	requestNoun,
	tallyActions,
	type ActivityCategoryDef,
	type ActivityGrammar,
	type ActivityKind,
} from "./activity-kind-defs";
import { contributionsNote } from "./activity-people-rows";
import { periodLabel, type ActivityPeriod } from "./activity-period";
import { ACTIVITY_CATEGORIES, type ActivityCategory } from "./activity-search";
import type { ActivityTally } from "./activity-tally";
import { CountCell, KindRow, SeriesRow, signed } from "./ActivityTrendChart";
import { CategoryLink } from "./CategoryLink";
import type { ActivityPeopleState } from "./workspace-people";

/** Workspace totals come from the filtered series. The people list can omit contributors. */
export function WorkspaceTrends({
	people,
	period,
	hideRequests,
}: {
	people: ActivityPeopleState;
	period: ActivityPeriod;
	/** The page counts the requests elsewhere: the trend leaves their block out. */
	hideRequests?: boolean;
}) {
	if (people.status === "error") {
		return (
			<QueryErrorAlert
				title="We could not load trends"
				error={people.error}
				pending={people.pending}
				onRetry={people.onRetry}
			/>
		);
	}
	if (people.status === "loading" || people.stale) {
		return (
			<LoadingRegion label="Loading trends…">
				<Skeleton className="h-48 w-full" />
			</LoadingRegion>
		);
	}
	return (
		<div className="space-y-4">
			{people.refreshFailure !== undefined && (
				<QueryErrorAlert
					title="We could not refresh trends"
					error={people.refreshFailure.error}
					pending={people.refreshFailure.pending}
					onRetry={people.refreshFailure.onRetry}
				/>
			)}
			<ActionTrends
				key={periodLabel(period)}
				span={people.people}
				series={people.people.actionSeries}
				hideRequests={hideRequests}
			/>
		</div>
	);
}

/**
 * Every category of activity over the period, under each other on one time axis: a week or a day
 * reads down the page across pull requests, reviews, comments and issues. A category keeps its own
 * scale, because the categories count different things.
 */
export function ActionTrends({
	series,
	span,
	personal,
	hideRequests = false,
}: {
	series: ActionSeries;
	span: DateSpan;
	personal?: { tally: ActivityTally; previous?: PreviousPeriod };
	/** The page counts the requests elsewhere: the trend leaves their block out. */
	hideRequests?: boolean;
}) {
	const grammar = useActivityGrammar();
	const nowMs = useNow();
	const [interval, setGrouping] = useState<Interval>(
		span.to.getTime() - span.from.getTime() <= 31 * millisecondsInDay ? "DAY" : "WEEK",
	);
	const unit = interval.toLowerCase();
	const all = ACTIVITY_CATEGORIES.map((category) => {
		const chart = actionChart(series, category, interval, span);
		const plotted = chart.kinds
			.filter(({ kind }) =>
				chart.buckets.some((bucket) =>
					bucket.kinds.some((value) => value.kind === kind && value.count !== 0),
				),
			)
			.map(({ kind }) => kind);
		return { category, chart, plotted, def: trendCategory(category, grammar) };
	});
	if (all.every(({ plotted }) => plotted.length === 0)) {
		return <EmptyState variant="plain" title="No activity in this period" />;
	}
	const groups = hideRequests ? all.filter(({ category }) => category !== "pull-requests") : all;
	// The dates stand once, under the last category that has columns.
	const charted = groups.filter(({ plotted }) => plotted.length > 0);
	const datedGroup = charted.at(-1);
	const label = (start: Date) => capitalise(utcBucketLabel(start, interval, span));
	return (
		<div className="space-y-5">
			<div className="flex flex-wrap items-center justify-between gap-3">
				<p className="flex items-center gap-1 text-xs text-muted-foreground">
					{capitalise(unit)}s use UTC.
					{!personal && (
						<InfoTip label="How contributions are counted">
							{contributionsNote(requestNoun(grammar))}
						</InfoTip>
					)}
				</p>
				<SegmentedControl<Interval>
					aria-label="Group activity by"
					value={interval}
					onValueChange={(value) => {
						if (value !== null) {
							setGrouping(value);
						}
					}}
				>
					<SegmentedControlItem value="DAY">Day</SegmentedControlItem>
					<SegmentedControlItem value="WEEK">Week</SegmentedControlItem>
				</SegmentedControl>
			</div>
			<div className="space-y-4">
				{groups.map((group) => (
					<TrendGroup
						key={group.category}
						{...group}
						interval={interval}
						span={span}
						label={label}
						nowMs={nowMs}
						dated={group === datedGroup}
						personal={personal}
					/>
				))}
			</div>
			<TrendTable groups={groups} interval={interval} label={label} />
		</div>
	);
}

interface TrendGroupData {
	category: ActivityCategory;
	chart: ReturnType<typeof actionChart>;
	plotted: readonly ActivityKind[];
	def: ActivityCategoryDef;
}

/** The trend counts each review decision. The tile counts each reviewed request once. */
function trendCategory(category: ActivityCategory, grammar: ActivityGrammar): ActivityCategoryDef {
	const def = activityCategory(category, grammar);
	return category === "reviews"
		? {
				...def,
				headline: {
					...def.headline,
					noun: { one: "review issued", many: "reviews issued" },
					column: "Reviews issued",
				},
			}
		: def;
}

/**
 * One category of the trend: its figures in the heading line, then one row per kind on the
 * category's own scale. Every category shares the columns, so a week reads down the page.
 */
function TrendGroup({
	category,
	chart,
	plotted,
	def,
	interval,
	span,
	label,
	nowMs,
	dated,
	personal,
}: TrendGroupData & {
	interval: Interval;
	span: DateSpan;
	label: (start: Date) => string;
	nowMs: number;
	/** The group whose last row carries the dates of every group. */
	dated: boolean;
	personal?: { tally: ActivityTally; previous?: PreviousPeriod };
}) {
	const summaryId = useId();
	const unit = interval.toLowerCase();
	const Icon = def.icon;
	const busiest = busiestWeek(chart.buckets);
	const previous = personal?.previous;
	const difference =
		previous && chart.total - actionTotal(category, tallyActions(previous.tally, def.kinds));
	const scaleMax = Math.max(
		0,
		...chart.buckets.flatMap((bucket) => bucket.kinds.map(({ count }) => count)),
	);
	const headlineRows = chart.buckets.map(({ start, count }) => ({
		start: start.getTime(),
		count,
	}));
	const withHeadline = hasText(def.headline.column) && chart.total > 0;
	const lastKind = chart.kinds.at(-1)?.kind;
	const opens =
		personal !== undefined &&
		(chart.kinds.some((kind) => kind.count > 0) || def.headline.count(personal.tally) > 0);
	return (
		<figure aria-labelledby={summaryId} className="@container space-y-2">
			<div className="flex flex-wrap items-baseline gap-x-6 gap-y-1 border-b pb-1.5">
				<p className="text-sm font-semibold">
					{opens ? (
						<CategoryLink
							category={category}
							aria-label={`Items in ${def.label}`}
							className="inline-flex items-center gap-1 underline-offset-4 hover:underline"
						>
							{def.label}
							<ChevronRightIcon aria-hidden className="size-4 text-muted-foreground" />
						</CategoryLink>
					) : (
						def.label
					)}
				</p>
				<dl className="flex flex-wrap items-baseline gap-x-5 gap-y-1 text-xs text-muted-foreground">
					<GroupFigure
						term={capitalise(def.headline.noun.many)}
						value={formatNumber(chart.total)}
					/>
					<GroupFigure
						term={`Average per ${unit}`}
						value={averagePerBucket(chart.total, chart.buckets.length)}
					/>
					{busiest && (
						<GroupFigure
							term={`Busiest ${unit}`}
							value={formatNumber(busiest.count)}
							note={label(busiest.week.start)}
						/>
					)}
					{previous && difference !== undefined && (
						<GroupFigure term={`vs ${previous.name}`} value={signed(difference)} />
					)}
				</dl>
			</div>
			<ul className="space-y-1">
				{withHeadline && (
					<SeriesRow
						icon={
							<span className="flex shrink-0 text-(--series)" style={{ "--series": def.fill }}>
								<Icon size={16} />
							</span>
						}
						name={def.headline.column ?? def.label}
						fill={def.fill}
						total={chart.total}
						rows={headlineRows}
						interval={interval}
						scaleMax={Math.max(0, ...headlineRows.map(({ count }) => count))}
						label={label}
						plot
						nowMs={nowMs}
						last={false}
						strong
						dense
					/>
				)}
				{chart.kinds.map((kind) => (
					<KindRow
						key={kind.kind}
						series={kind}
						buckets={chart.buckets}
						interval={interval}
						scaleMax={scaleMax}
						label={label}
						plot={plotted.length > 0}
						muted={!plotted.includes(kind.kind)}
						nowMs={nowMs}
						last={dated && kind.kind === lastKind}
						scaleLabel={kind.kind === plotted[0]}
						dense
					/>
				))}
			</ul>
			<figcaption id={summaryId} className="sr-only">
				{interval === "DAY"
					? describeCount(chart.total, def.headline.noun)
					: countedWeeksSummary(chart.total, chart.buckets, span, def.headline.noun)}
			</figcaption>
		</figure>
	);
}

/** One figure of a group's heading line: what it is, muted, then its value, strong. */
function GroupFigure({ term, value, note }: { term: string; value: string; note?: string }) {
	return (
		<div className="flex items-baseline gap-1.5">
			<dt>{term}</dt>
			<dd className="font-semibold text-foreground tabular-nums">
				{value}
				{note !== undefined && (
					<span className="ml-1.5 font-normal text-muted-foreground">
						<span className="sr-only"> in </span>
						{note}
					</span>
				)}
			</dd>
		</div>
	);
}

/** Every series of the trend as one table: a row per bucket, the kinds grouped by category. */
function TrendTable({
	groups,
	interval,
	label,
}: {
	groups: readonly TrendGroupData[];
	interval: Interval;
	label: (start: Date) => string;
}) {
	const grammar = useActivityGrammar();
	const unit = interval.toLowerCase();
	const buckets = groups[0]?.chart.buckets ?? [];
	return (
		<Collapsible>
			<CollapsibleSummary>Show as table</CollapsibleSummary>
			<CollapsibleContent className="pt-2">
				<Table bordered aria-label={`Activity by ${unit}`}>
					<TableHeader>
						<TableRow variant="static">
							<TableHead pinned rowSpan={2}>
								<span className="block min-w-28 wrap-anywhere whitespace-normal">
									{capitalise(unit)}
								</span>
							</TableHead>
							{groups.map(({ category, chart, def }) => (
								<TableHead
									key={category}
									scope="colgroup"
									colSpan={chart.kinds.length + (hasText(def.headline.column) ? 1 : 0)}
								>
									{def.label}
								</TableHead>
							))}
						</TableRow>
						<TableRow variant="static">
							{groups.flatMap(({ category, chart, def }) => [
								...chart.kinds.map(({ kind }) => (
									<TableHead
										key={kind}
										numeric
										aria-label={`${def.label}: ${activityKind(kind, grammar).label}`}
									>
										{activityKind(kind, grammar).label}
									</TableHead>
								)),
								hasText(def.headline.column) && (
									<TableHead key={category} numeric>
										{def.headline.column}
									</TableHead>
								),
							])}
						</TableRow>
					</TableHeader>
					<TableBody>
						{buckets.map((bucket, row) => (
							<TableRow key={bucket.start.getTime()} variant="static">
								<TableCell pinned>
									<span className="block min-w-28 wrap-anywhere whitespace-normal">
										{label(bucket.start)}
									</span>
								</TableCell>
								{groups.flatMap(({ category, chart, def }) => {
									const cells = chart.buckets[row];
									return [
										...(cells?.kinds ?? []).map(({ kind, count: value }) => (
											<CountCell key={kind} count={value} />
										)),
										hasText(def.headline.column) && (
											<CountCell key={category} count={cells?.count ?? 0} />
										),
									];
								})}
							</TableRow>
						))}
					</TableBody>
				</Table>
			</CollapsibleContent>
		</Collapsible>
	);
}
