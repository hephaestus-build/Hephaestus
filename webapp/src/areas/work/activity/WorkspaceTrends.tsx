import { millisecondsInDay } from "date-fns/constants";
import { use, useState } from "react";
import { InfoTip } from "@/components/patterns/content/InfoTip";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import type { DateSpan } from "@/components/patterns/metrics/time-buckets";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { LoadingRegion } from "@/components/ui/loading-region";
import { SegmentedControl, SegmentedControlItem } from "@/components/ui/segmented-control";
import { Skeleton } from "@/components/ui/skeleton";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { capitalise } from "@/lib/text";
import {
	actionChart,
	actionTotal,
	type ActionSeries,
	type Interval,
} from "./activity-action-chart";
import type { PreviousPeriod } from "./activity-buckets";
import { ActivityDetailSource, useActivityGrammar } from "./activity-grammar";
import { activityCategory, requestNoun, tallyActions } from "./activity-kind-defs";
import { contributionsNote } from "./activity-people-rows";
import { periodLabel, type ActivityPeriod } from "./activity-period";
import { ACTIVITY_CATEGORIES, categoryLevel, type ActivityCategory } from "./activity-search";
import type { ActivityTally } from "./activity-tally";
import type { ActivityPeopleState } from "./ActivityPeopleTable";
import { TrendPlot } from "./ActivityTrendChart";

/** Workspace totals come from the filtered series. The people list can omit contributors. */
export function WorkspaceTrends({
	people,
	period,
}: {
	people: ActivityPeopleState;
	period: ActivityPeriod;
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
			/>
		</div>
	);
}

export function ActionTrends({
	series,
	span,
	personal,
}: {
	series: ActionSeries;
	span: DateSpan;
	personal?: { tally: ActivityTally; previous?: PreviousPeriod };
}) {
	const source = use(ActivityDetailSource);
	const grammar = useActivityGrammar();
	const [interval, setGrouping] = useState<Interval>(
		span.to.getTime() - span.from.getTime() <= 31 * millisecondsInDay ? "DAY" : "WEEK",
	);
	const [category, setCategory] = useState<ActivityCategory>("pull-requests");
	const chart = actionChart(series, category, interval, span);
	const def = activityCategory(category, grammar);

	const { previous } = personal ?? {};

	const definition =
		category === "reviews"
			? {
					...def,
					headline: {
						...def.headline,
						noun: { one: "review issued", many: "reviews issued" },
						column: "Reviews issued",
					},
				}
			: def;
	return (
		<Tabs<ActivityCategory>
			value={category}
			onValueChange={(value) => {
				if (value !== null) {
					setCategory(value);
				}
			}}
		>
			<div className="flex flex-wrap items-center justify-between gap-3">
				<TabsList variant="line" aria-label="Activity category">
					{ACTIVITY_CATEGORIES.map((key) => (
						<TabsTrigger key={key} value={key}>
							{activityCategory(key, grammar).label}
						</TabsTrigger>
					))}
				</TabsList>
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
			{ACTIVITY_CATEGORIES.map((key) => (
				<TabsContent key={key} value={key}>
					{key === category && (
						<div className="space-y-3 pt-3">
							<TrendPlot
								chart={chart}
								def={definition}
								span={span}
								interval={interval}
								stale={false}
								term={capitalise(definition.headline.noun.many)}
								withHeadline={definition.headline.column !== undefined}
								info={
									!personal && (
										<InfoTip
											label="How contributions are counted"
											nameContext={definition.headline.noun.many}
										>
											{contributionsNote(requestNoun(grammar))}
										</InfoTip>
									)
								}
								previous={
									previous && {
										name: previous.name,
										total: actionTotal(category, tallyActions(previous.tally, def.kinds)),
									}
								}
							/>
							{personal &&
								(chart.kinds.some((kind) => kind.count > 0) ||
									def.headline.count(personal.tally) > 0) && (
									<DetailStackLink
										entry={categoryLevel(category)}
										levelSearch={source === undefined ? undefined : { source }}
										className="text-sm font-medium underline underline-offset-4"
									>
										Items in this chart
									</DetailStackLink>
								)}
						</div>
					)}
				</TabsContent>
			))}
		</Tabs>
	);
}
