import type { ReviewOverview, ReviewPracticeCounts } from "@/api/types.gen";
import { OutcomeMix } from "@/areas/reviews/admin/practice-reviews/OutcomeMix";
import {
	feedbackSlots,
	markedIncorrectSlot,
	type OutcomeScope,
	OUTCOME_LEGEND_LABELS,
	resultSlots,
	slotsTotal,
} from "@/areas/reviews/admin/practice-reviews/review-outcomes";
import { ReviewListLink } from "@/areas/reviews/admin/practice-reviews/ReviewListLink";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { OutcomeLegend, OutcomeStrip } from "@/components/practice-vocabulary/OutcomeStrip";
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";
import { toUtcDayParam } from "@/lib/date-range-search";
import { formatUtcDayRange } from "@/lib/dates";
import type { PanelState } from "@/lib/panel-state";
import { exactCount, sumText } from "@/lib/small-counts";

export interface PracticeReviewPeriod {
	from: Date;
	to: Date;
	reviews: ReviewPracticeCounts | undefined;
}

interface PracticeReviewPeriodsProps {
	workspaceSlug: string;
	state: PanelState<{ previous: PracticeReviewPeriod; current: PracticeReviewPeriod }>;
	practiceSlug: string;
}

export function practiceReviewPeriod(overview: ReviewOverview, practiceSlug: string) {
	return {
		from: overview.from,
		to: overview.to,
		reviews: overview.practices.find((row) => row.practiceSlug === practiceSlug),
	};
}

function countsOf(period: PracticeReviewPeriod, scope?: OutcomeScope) {
	const { reviews } = period;
	if (reviews === undefined) {
		return { slots: [], total: { count: 0, missing: 0 } };
	}
	if (reviews.results === null) {
		return { slots: [], total: null };
	}
	const slots = resultSlots(reviews.results, scope);
	return { slots, total: slotsTotal(slots) };
}

const DAY = 24 * 60 * 60 * 1000;

function scopeOf(period: PracticeReviewPeriod, practiceSlug: string) {
	return {
		practiceSlug,
		from: toUtcDayParam(period.from),
		to: toUtcDayParam(new Date(period.to.getTime() - DAY)),
	};
}

export function PracticeOutcomeStrip({
	workspaceSlug,
	practiceSlug,
	period,
	previous,
	showTotal = false,
}: {
	workspaceSlug: string;
	practiceSlug: string;
	period: PracticeReviewPeriod;
	previous?: PracticeReviewPeriod;
	showTotal?: boolean;
}) {
	const scope = scopeOf(period, practiceSlug);
	const { slots, total } = countsOf(period, scope);
	const count = exactCount(total);
	const before = previous === undefined ? undefined : exactCount(countsOf(previous).total);
	const delta = before === undefined || count === undefined ? undefined : count - before;
	const legend = slots.map((slot) => ({
		...slot,
		link: slot.target && <ReviewListLink workspaceSlug={workspaceSlug} destination={slot.target} />,
	}));
	const label = "Review results in this period";
	const visible = legend.filter((slot) => slot.count > 0);
	const search = { from: scope.from, to: scope.to, practiceSlug: [practiceSlug] };
	const resultList = (
		<ReviewListLink workspaceSlug={workspaceSlug} destination={{ list: "results", search }} />
	);
	return (
		<div className="space-y-1 text-muted-foreground">
			{count === 0 ? (
				<p>No results in 30 days</p>
			) : (
				<>
					{showTotal && total != null && total.count > 0 && (
						<div className="font-medium text-foreground">
							{count === undefined ? (
								`${sumText(total)} results`
							) : (
								<InlineLink render={resultList} tone="count">
									{count} {count === 1 ? "result" : "results"}
								</InlineLink>
							)}
						</div>
					)}
					{count === undefined ? (
						<>
							<OutcomeLegend slots={visible} label={label} />
							<p>{visible.length > 0 ? "Some results hidden" : "Results hidden"}</p>
						</>
					) : (
						<OutcomeStrip slots={legend} label={label} />
					)}
				</>
			)}
			{delta !== undefined && (count !== 0 || delta !== 0) && (
				<p>
					{delta === 0
						? "Same count as previous 30 days"
						: `${Math.abs(delta)} ${delta > 0 ? "more" : "fewer"} than previous 30 days`}
				</p>
			)}
		</div>
	);
}

export function PracticeReviewPeriods({
	workspaceSlug,
	state,
	practiceSlug,
}: PracticeReviewPeriodsProps) {
	return (
		<Section
			title="In real reviews"
			description="Compare the last 30 complete days with the 30 before them. Personal reviews are private."
		>
			{state.status === "loading" && (
				<div role="status" aria-busy="true" aria-label="Loading review periods">
					<Skeleton className="h-28 w-full" />
				</div>
			)}
			{state.status === "error" && (
				<QueryErrorAlert
					title="We could not load review outcomes"
					error={state.error}
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			)}
			{state.status === "ready" && (
				<div className="grid gap-4 lg:grid-cols-2">
					<PeriodCard
						period={state.current}
						previous={state.previous}
						label="Last 30 days"
						practiceSlug={practiceSlug}
						workspaceSlug={workspaceSlug}
					/>
					<PeriodCard
						period={state.previous}
						label="Previous 30 days"
						practiceSlug={practiceSlug}
						workspaceSlug={workspaceSlug}
					/>
				</div>
			)}
		</Section>
	);
}

function PeriodCard({
	period,
	previous,
	label,
	practiceSlug,
	workspaceSlug,
}: {
	period: PracticeReviewPeriod;
	previous?: PracticeReviewPeriod;
	label: string;
	practiceSlug: string;
	workspaceSlug: string;
}) {
	const scope = scopeOf(period, practiceSlug);
	const feedback = period.reviews?.feedback;
	const marked = period.reviews?.resultsMarkedIncorrect;
	const checked = marked === undefined ? undefined : markedIncorrectSlot(marked, scope);
	return (
		<Section
			level={3}
			title={label}
			description={formatUtcDayRange(period.from, new Date(period.to.getTime() - DAY))}
			className="min-w-0 rounded-lg border p-4"
		>
			<PracticeOutcomeStrip
				workspaceSlug={workspaceSlug}
				practiceSlug={practiceSlug}
				period={period}
				previous={previous}
				showTotal
			/>
			{checked && (
				<OutcomeLegend
					slots={[
						{
							...checked,
							link: checked.target && (
								<ReviewListLink workspaceSlug={workspaceSlug} destination={checked.target} />
							),
						},
					]}
					label="Results checked by an admin"
					quiet
				/>
			)}
			{feedback && (
				<OutcomeMix
					total={slotsTotal(feedbackSlots(feedback))}
					slots={feedbackSlots(feedback, scope)}
					noun={() => "feedback"}
					label={OUTCOME_LEGEND_LABELS.feedback}
					totalLink={
						<ReviewListLink
							workspaceSlug={workspaceSlug}
							destination={{
								list: "feedback",
								search: { from: scope.from, to: scope.to, practiceSlug: [practiceSlug] },
							}}
						/>
					}
					workspaceSlug={workspaceSlug}
				/>
			)}
		</Section>
	);
}
