import type { ReviewPracticeCounts } from "@/api/types.gen";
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
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";
import { toUtcDayParam } from "@/lib/date-range-search";
import { formatUtcDayRange } from "@/lib/dates";
import type { PanelState } from "@/lib/panel-state";
import { exactCount } from "@/lib/small-counts";
import { hasText } from "@/lib/text";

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

function countsOf(period: PracticeReviewPeriod, scope: OutcomeScope) {
	const { reviews } = period;
	if (reviews === undefined || reviews.results === null) {
		return { slots: [], total: null };
	}
	const slots = resultSlots(reviews.results, scope);
	return { slots, total: slotsTotal(slots) };
}

const DAY = 24 * 60 * 60 * 1000;

export function PracticeReviewPeriods({
	workspaceSlug,
	state,
	practiceSlug,
}: PracticeReviewPeriodsProps) {
	const scopeOf = (period: PracticeReviewPeriod) => ({
		practiceSlug,
		from: toUtcDayParam(period.from),
		to: toUtcDayParam(new Date(period.to.getTime() - DAY)),
	});
	let max = 1;
	if (state.status === "ready") {
		max = Math.max(
			1,
			exactCount(countsOf(state.previous, {}).total) ?? 0,
			exactCount(countsOf(state.current, {}).total) ?? 0,
		);
	}
	return (
		<Section
			title="In real reviews"
			description="Compare the last seven complete days with the seven before them. Personal reviews are private."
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
						label="Last seven days"
						scope={scopeOf(state.current)}
						workspaceSlug={workspaceSlug}
						scale={max}
					/>
					<PeriodCard
						period={state.previous}
						label="Previous seven days"
						scope={scopeOf(state.previous)}
						workspaceSlug={workspaceSlug}
						scale={max}
					/>
				</div>
			)}
		</Section>
	);
}

function PeriodCard({
	period,
	label,
	scope,
	workspaceSlug,
	scale,
}: {
	period: PracticeReviewPeriod;
	label: string;
	scope: OutcomeScope;
	workspaceSlug: string;
	scale: number;
}) {
	const { slots, total } = countsOf(period, scope);
	const feedback = period.reviews?.feedback;
	const marked = period.reviews?.resultsMarkedIncorrect;
	const count = exactCount(total);
	const scopeSearch = {
		from: scope.from,
		to: scope.to,
		practiceSlug: hasText(scope.practiceSlug) ? [scope.practiceSlug] : undefined,
	};
	const readResults = (
		<InlineLink
			render={
				<ReviewListLink
					workspaceSlug={workspaceSlug}
					destination={{ list: "results", search: scopeSearch }}
				/>
			}
		>
			Open observations
		</InlineLink>
	);
	return (
		<Section
			level={3}
			title={label}
			description={formatUtcDayRange(period.from, new Date(period.to.getTime() - DAY))}
			className="min-w-0 rounded-lg border p-4"
		>
			{period.reviews === undefined ? (
				<p className="text-sm text-muted-foreground">No observations in this period.</p>
			) : (
				<>
					<OutcomeMix
						total={total}
						slots={slots}
						flags={
							marked === undefined
								? undefined
								: {
										label: OUTCOME_LEGEND_LABELS.checkedResults,
										slots: [markedIncorrectSlot(marked, scope)],
									}
						}
						noun={(number) => (number === 1 ? "observation" : "observations")}
						label={OUTCOME_LEGEND_LABELS.results}
						workspaceSlug={workspaceSlug}
						link={readResults}
					>
						{count !== undefined && (
							<div className="h-2 overflow-hidden rounded-full bg-muted" aria-hidden>
								<div
									className="h-2 w-(--period-width) rounded-full bg-primary"
									style={{ "--period-width": `${(100 * count) / scale}%` }}
								/>
							</div>
						)}
					</OutcomeMix>
					{feedback && (
						<OutcomeMix
							total={slotsTotal(feedbackSlots(feedback))}
							slots={feedbackSlots(feedback, scope)}
							noun={() => "feedback"}
							label={OUTCOME_LEGEND_LABELS.feedback}
							workspaceSlug={workspaceSlug}
						/>
					)}
				</>
			)}
		</Section>
	);
}
