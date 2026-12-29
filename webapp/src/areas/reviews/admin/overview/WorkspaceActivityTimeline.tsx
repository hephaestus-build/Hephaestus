import { type ReactNode, useRef, useState } from "react";

import {
	REVIEW_RANGE_DEFS,
	REVIEW_RANGE_OPTIONS,
} from "@/areas/reviews/admin/practice-reviews/review-range";
import { DayLanes, type LaneSelection } from "@/components/patterns/metrics/DayLanes";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { formatNumber } from "@/lib/numbers";
import type { ProviderType } from "@/lib/provider/provider-terms";

import { activityLanes, mentoringRuns, runs } from "./activity-lanes";
import { overviewNews } from "./overview-news";
import {
	axisTicks,
	hasFewReviews,
	intervalLabels,
	modelCalls,
	type PeriodView,
	selectedBuckets,
	selectedSearch,
	selectedSpan,
	selectionLabel,
	stageTotal,
	within,
} from "./overview-period";
import { OverviewNews } from "./OverviewNews";
import { PeriodSection, type PeriodSectionProps } from "./PeriodSection";
import { cost } from "./resource-figures";
import { SelectedDays } from "./SelectedDays";
import { SelectedWork, type SelectedWorkState } from "./SelectedWork";

interface TimelineProps {
	workspaceSlug: string;
	selection: LaneSelection | undefined;
	onSelectionChange: (selection: LaneSelection | undefined) => void;
	/** The reviews of the selected days, or of the whole period while it has five or fewer. */
	work?: SelectedWorkState;
	provider?: ProviderType;
	budget?: ReactNode;
}

export type WorkspaceActivityTimelineProps = TimelineProps & PeriodSectionProps;

/**
 * Everything that happened in a period, on one axis: from a review to its results, the feedback and
 * what it cost. A day under the pointer shows its own figures in every lane at once. A pressed day,
 * or a dragged period, stays, and the reviews behind it open under the chart.
 */
export function WorkspaceActivityTimeline({
	state,
	range,
	onRangeChange,
	...timeline
}: WorkspaceActivityTimelineProps) {
	const bucket = state.status === "ready" ? state.period.overview.bucket : "DAY";
	const unit = { HOUR: "Hour", DAY: "Day", WEEK: "Week", MONTH: "Month" }[bucket];
	return (
		<PeriodSection
			title={`${unit} by ${unit.toLowerCase()}`}
			options={REVIEW_RANGE_OPTIONS}
			state={state}
			range={range}
			onRangeChange={onRangeChange}
		>
			{(view) => <Timeline {...timeline} {...view} unit={unit} />}
		</PeriodSection>
	);
}

const count = (amount: number | null, noun: string) =>
	amount === null
		? `${noun}s not shown`
		: `${formatNumber(amount)} ${noun}${amount === 1 ? "" : "s"}`;

function Timeline({
	unit,
	workspaceSlug,
	period,
	previous,
	range,
	scope,
	mentoring: mentoringRead,
	usage: usageRead,
	details,
	selection,
	onSelectionChange,
	work,
	provider,
	budget,
}: TimelineProps & PeriodView & { unit: string }) {
	const [inspected, setInspected] = useState<number>();
	const list = useRef<HTMLElement>(null);
	const { overview, activity, usage } = period;
	// Today is a day on the week's axis, so choosing it moves nothing.
	const rangeDef = REVIEW_RANGE_DEFS[range === "today" ? "7d" : range];
	const previousName = rangeDef.previous;

	const intervals = intervalLabels(overview);
	const last = intervals.length - 1;
	const view = inspected === undefined ? selection : { from: inspected, to: inspected };
	const few = hasFewReviews(overview);
	const input = { few, workspaceSlug, period, previous, previousName, scope, provider };
	const rest = activityLanes(input);
	const lanes = view ? activityLanes({ ...input, view }) : rest;
	const mentoring = mentoringRuns(period);
	const spanAt = (index: number) => selectedSpan(overview, { from: index, to: index });
	const news = overviewNews({ current: period, previous, previousName, scope });
	const describe = (index: number) => {
		const own = selectedBuckets(overview, { from: index, to: index });
		return [
			intervals[index],
			count(stageTotal(own, "reviews"), "review"),
			count(stageTotal(own, "results"), "result"),
			count(stageTotal(own, "feedback"), "feedback item"),
			...(activity ? [count(runs(within(mentoring, spanAt(index))), "mentoring run")] : []),
			...(usage ? [`${cost(within(modelCalls(period), spanAt(index)))} spent`] : []),
		].join(", ");
	};
	return (
		<>
			{mentoringRead?.status === "error" && (
				<QueryErrorAlert title="We could not load mentoring" {...mentoringRead} />
			)}
			{usageRead?.status === "error" && (
				<QueryErrorAlert title="We could not load AI usage" {...usageRead} />
			)}
			{Object.entries(details ?? {}).map(
				([subject, read]) =>
					read.status === "error" && (
						<QueryErrorAlert
							key={subject}
							title={`We could not load ${subject}`}
							retrySubject={subject}
							{...read}
						/>
					),
			)}
			{lanes.length === 0 && activity && usage && (
				<p className="text-sm text-muted-foreground">No activity {rangeDef.during}.</p>
			)}
			{lanes.length > 0 && (
				<div className="@container grid gap-4">
					<OverviewNews
						news={news}
						unit={unit.toLowerCase()}
						covers={range === "today" ? "Last 7 days" : undefined}
						quiet={selection !== undefined}
						workspaceSlug={workspaceSlug}
						onShowDays={onSelectionChange}
					/>
					<Card size="sm">
						<CardContent>
							<DayLanes
								label={unit}
								lanes={lanes}
								sizes={rest}
								intervals={intervals}
								ticks={axisTicks(overview)}
								corner={
									view === undefined &&
									previous && <span>vs {previousName.replace("the ", "")}</span>
								}
								head={
									selection ? (
										<SelectedDays
											label={selectionLabel(overview, selection)}
											reviews={stageTotal(selectedBuckets(overview, selection), "reviews")}
											selection={selection}
											last={last}
											onSelectionChange={onSelectionChange}
											onOpenReviews={() => {
												list.current?.scrollIntoView({ block: "center" });
											}}
										/>
									) : (
										<>
											Each row has its own scale.
											<span className="ms-auto @4xl:hidden">
												<Button
													variant="outline"
													size="sm"
													onClick={() => onSelectionChange({ from: last, to: last })}
												>
													Choose a {unit.toLowerCase()}
												</Button>
											</span>
										</>
									)
								}
								inspected={inspected}
								onInspectedChange={setInspected}
								selection={selection}
								onSelectionChange={onSelectionChange}
								describe={describe}
							/>
							{budget != null && <div className="mt-3 border-t">{budget}</div>}
						</CardContent>
					</Card>
					{work && (selection !== undefined || few) && (
						<Card size="sm">
							<CardContent>
								<SelectedWork
									ref={list}
									workspaceSlug={workspaceSlug}
									title={
										selection ? selectionLabel(overview, selection) : `Reviews ${rangeDef.during}`
									}
									state={work}
									search={selectedSearch(overview, scope, selection)}
									now={overview.to}
								/>
							</CardContent>
						</Card>
					)}
				</div>
			)}
		</>
	);
}
