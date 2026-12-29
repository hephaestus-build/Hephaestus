import { CircleAlertIcon, CoinsIcon, MessagesSquareIcon, WorkflowIcon } from "lucide-react";
import type { ReactElement, ReactNode } from "react";

import type { CardFigure } from "@/areas/reviews/admin/practice-reviews/CardFigures";
import {
	type OutcomeScope,
	type ReviewListTarget,
	scopeSearch,
} from "@/areas/reviews/admin/practice-reviews/review-outcomes";
import {
	REVIEW_RANGE_DEFS,
	REVIEW_RANGE_OPTIONS,
} from "@/areas/reviews/admin/practice-reviews/review-range";
import { ReviewListLink } from "@/areas/reviews/admin/practice-reviews/ReviewListLink";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Card, CardContent } from "@/components/ui/card";
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";
import { formatCostUsd } from "@/lib/money";
import { formatCompactNumber, formatNumber } from "@/lib/numbers";
import type { LoadState } from "@/lib/panel-state";
import { REVIEW_FIGURE_WITHHELD } from "@/lib/small-counts";

import { mentoringRuns, runs } from "./activity-lanes";
import { ActivityCard } from "./ActivityCard";
import { mentoringFailures, needsALook, reviewFailures, RUN_FAILURES } from "./failures";
import {
	type ActivityPart,
	daysOfSelection,
	earlierCounts,
	modelCalls,
	type OverviewPeriod,
	type PeriodView,
	type ReadAt,
	reviewsAt,
	runDays,
	selectedSpan,
	stageTotal,
	within,
} from "./overview-period";
import { PeriodSection, type PeriodSectionProps } from "./PeriodSection";
import {
	type PracticeInUse,
	practiceResultsRows,
	type PracticeResultsRow,
} from "./practice-results";
import { PracticeResultsCard } from "./PracticeResultsCard";
import { charges, cost, measuredTokens, seconds } from "./resource-figures";
import { runSlots } from "./run-outcomes";

/** Today has too few results to judge a practice. "Now" and the page of a card show it. */
const RANGES = REVIEW_RANGE_OPTIONS.filter(({ value }) => value !== "today");

const spanAt = ({ overview }: OverviewPeriod, index: number) =>
	selectedSpan(overview, { from: index, to: index });

const mentoringAt: ReadAt = (period, index) =>
	period.activity ? runs(within(mentoringRuns(period), spanAt(period, index))) : null;

const spendAt: ReadAt = (period, index) => {
	const calls = within(modelCalls(period), spanAt(period, index));
	return !period.usage || calls.some(({ unmeasured }) => unmeasured > 0) ? null : charges(calls);
};

interface SummaryProps {
	workspaceSlug: string;
	/** The practices in use, in the workspace's order. Absent while they load. */
	practices?: readonly PracticeInUse[];
	/** Whether a practice in use can send feedback. */
	feedbackSupported?: boolean;
	/** One part of the page with every day and measure, with the days of the selected bar. */
	activityLink: (part: ActivityPart, days?: ReturnType<typeof daysOfSelection>) => ReactElement;
	/** The month's budget for each payer, from the area that owns it. */
	budget?: ReactNode;
}

export type WorkspaceActivitySummaryProps = SummaryProps & PeriodSectionProps;

/**
 * Which practices the work does not meet, and whether those results can be trusted. The work, the
 * conversations and the cost behind them stand beside it, one measure in each card.
 */
export function WorkspaceActivitySummary({
	state,
	range,
	onRangeChange,
	...summary
}: WorkspaceActivitySummaryProps) {
	return (
		<PeriodSection
			title="Activity"
			options={RANGES}
			state={state}
			range={range}
			onRangeChange={onRangeChange}
		>
			{(view) => <Summary {...summary} {...view} />}
		</PeriodSection>
	);
}

function Summary({
	workspaceSlug,
	period,
	previous,
	practices,
	range,
	scope,
	mentoring: mentoringRead,
	usage: usageRead,
	feedbackSupported = true,
	activityLink,
	budget,
}: SummaryProps & PeriodView) {
	const { overview, activity, usage } = period;
	const calls = modelCalls(period);
	const rangeDef = REVIEW_RANGE_DEFS[range];
	const rows = practices && practiceResultsRows(practices, overview, previous?.overview);
	const mentoring = mentoringRuns(period);
	const search = scopeSearch(scope);
	const opens = (destination: ReviewListTarget) => ({
		render: <ReviewListLink workspaceSlug={workspaceSlug} destination={destination} />,
	});
	const card = (part: ActivityPart, read: ReadAt) => ({
		link: activityLink(part),
		linkForDay: (day: Date) => {
			const index = overview.buckets.findIndex(({ start }) => start.getTime() === day.getTime());
			return activityLink(part, daysOfSelection(overview, { from: index, to: index }));
		},
		overview,
		bars: overview.buckets.map(({ start }, index) => ({
			start: start.getTime(),
			count: read(period, index),
		})),
		previous: earlierCounts(period, previous, read),
	});
	const total = stageTotal(overview.buckets, "reviews");
	const totalBefore = previous && stageTotal(previous.overview.buckets, "reviews");
	const { reviews, feedback } = overview;
	const tokens = measuredTokens(calls);
	const marks = earlierCounts(period, previous, reviewsAt)?.label;
	const alert = needsALook(
		mentoringFailures(mentoring, overview),
		previous?.activity && mentoringFailures(mentoringRuns(previous), previous.overview),
	);
	return (
		<div className="@container grid gap-4">
			<SuspectCriteria rows={rows ?? []} workspaceSlug={workspaceSlug} scope={scope} />
			<div className="grid items-start gap-4 @4xl:grid-cols-[minmax(0,3fr)_minmax(0,2fr)]">
				<PracticeResultsCard
					workspaceSlug={workspaceSlug}
					link={activityLink("results")}
					results={overview.results}
					rows={rows}
					scope={scope}
					periodName={rangeDef.label}
					previousName={previous && "Before"}
				/>
				<div className="grid gap-4 @2xl:grid-cols-3 @4xl:grid-cols-1">
					<ActivityCard
						{...card("reviews", reviewsAt)}
						icon={WorkflowIcon}
						title="Reviews"
						measure="Reviews"
						value={total === null ? REVIEW_FIGURE_WITHHELD : formatNumber(total)}
						before={totalBefore == null ? undefined : formatNumber(totalBefore)}
						figures={[
							figure("complete", reviews.complete, "complete", {
								link: opens({ list: "reviews", search: { ...search, status: ["COMPLETE"] } }),
							}),
							figure("partial", reviews.partial, "partial", {
								link: opens({ list: "reviews", search: { ...search, status: ["PARTIAL"] } }),
								optional: true,
							}),
							figure("failed", reviews.failed, "failed", {
								link: opens({ list: "reviews", search: { ...search, status: ["FAILED"] } }),
								alert: needsALook(
									reviewFailures(overview),
									previous && reviewFailures(previous.overview),
								),
							}),
							figure("canceled", reviews.cancelled, "canceled", {
								link: opens({ list: "reviews", search: { ...search, status: ["CANCELLED"] } }),
								optional: true,
							}),
							figure("feedback", feedback?.delivered ?? null, "feedback delivered", {
								optional: !feedbackSupported,
								link: opens({ list: "feedback", search: { ...search, state: ["DELIVERED"] } }),
							}),
						].flat()}
					/>
					{activity ? (
						<ActivityCard
							{...card("mentoring", mentoringAt)}
							icon={MessagesSquareIcon}
							title="Mentoring"
							measure="Mentoring runs"
							unit="runs"
							value={formatNumber(runs(mentoring))}
							before={previous?.activity && formatNumber(runs(mentoringRuns(previous)))}
							figures={[
								figure("review", runs(mentoring, "FEEDBACK"), "after a review"),
								figure("message", runs(mentoring, "TURN"), "from a message"),
								figure(
									"people",
									activity.knownParticipants,
									activity.knownParticipants === 1 ? "person" : "people",
									{ optional: true },
								),
								...runSlots(mentoring)
									.filter(({ key }) => RUN_FAILURES.has(key))
									.map(({ key, count, label }) =>
										figure(
											key,
											count,
											key === "DEADLINE" ? `${count === 1 ? "run" : "runs"} ${label}` : label,
											{ alert },
										),
									),
							].flat()}
						/>
					) : (
						<Unread name="mentoring" read={mentoringRead} />
					)}
					{usage ? (
						<ActivityCard
							{...card("resources", spendAt)}
							icon={CoinsIcon}
							title="Resources"
							measure="AI spend"
							unit="AI spend"
							value={calls.length === 0 ? formatCostUsd(0) : cost(calls)}
							before={
								previous?.usage && previous.usage.models.length > 0
									? cost(previous.usage.models)
									: undefined
							}
							formatValue={formatCostUsd}
							figures={[
								...(activity
									? [{ key: "time", value: seconds(runDays(period), "elapsed"), term: "run time" }]
									: []),
								{
									key: "tokens",
									value: tokens === null ? "Unavailable" : formatCompactNumber(tokens),
									term: "tokens",
								},
							]}
						>
							{budget}
						</ActivityCard>
					) : (
						<Unread name="AI usage" read={usageRead}>
							{budget}
						</Unread>
					)}
				</div>
			</div>
			{marks !== undefined && (
				<p className="flex items-center gap-1.5 text-xs text-muted-foreground @4xl:justify-end">
					<span aria-hidden className="w-3.5 border-t border-muted-foreground" />
					{marks}
				</p>
			)}
		</div>
	);
}

/** Holds the place of a card whose own read is not there, so that the others still count. */
function Unread({
	name,
	read,
	children,
}: {
	name: string;
	read?: LoadState;
	children?: ReactNode;
}) {
	return (
		<Card size="sm">
			<CardContent className="grid gap-3">
				{read?.status === "error" ? (
					<QueryErrorAlert title={`We could not load ${name}`} {...read} />
				) : (
					<Skeleton className="h-36 w-full" role="status" aria-label={`Loading ${name}…`} />
				)}
				{children}
			</CardContent>
		</Card>
	);
}

/** A list, so that a figure that is only worth its place above zero can stay out. */
function figure(
	key: string,
	count: number | null,
	term: string,
	{
		link,
		optional = false,
		alert,
	}: { link?: CardFigure["link"]; optional?: boolean; alert?: boolean } = {},
): CardFigure[] {
	if (count === 0) {
		return optional ? [] : [{ key, term, value: "0", none: true }];
	}
	return [
		count === null
			? { key, term, value: REVIEW_FIGURE_WITHHELD }
			: { key, term, value: formatNumber(count), link, alert },
	];
}

/** Stands first: wrong criteria make every other number of the practice wrong. */
function SuspectCriteria({
	rows,
	workspaceSlug,
	scope,
}: {
	rows: readonly PracticeResultsRow[];
	workspaceSlug: string;
	scope: OutcomeScope;
}) {
	return rows
		.filter(({ suspect }) => suspect)
		.map(({ slug, name }) => (
			<Alert key={slug} variant="warning">
				<CircleAlertIcon aria-hidden />
				<AlertTitle>Check the criteria of “{name}”</AlertTitle>
				<AlertDescription>
					<p>
						Many of its results are marked incorrect. Read them before you rely on this practice.{" "}
						<InlineLink
							tone="prose"
							render={
								<ReviewListLink
									workspaceSlug={workspaceSlug}
									destination={{
										list: "results",
										search: { ...scopeSearch(scope), practiceSlug: [slug], markedIncorrect: true },
									}}
								/>
							}
						>
							Open marked results
						</InlineLink>
					</p>
				</AlertDescription>
			</Alert>
		));
}
