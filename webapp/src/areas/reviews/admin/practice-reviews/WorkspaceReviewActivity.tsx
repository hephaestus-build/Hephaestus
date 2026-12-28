import { Link } from "@tanstack/react-router";

import type { Practice } from "@/api/types.gen";
import { detailStackKey } from "@/components/patterns/details/drawer/detail-stack";
import { Section } from "@/components/patterns/page/Section";
import { RangeControls } from "@/components/patterns/results/RangeControls";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { workspaceAdminEntries } from "@/lib/commands/admin-pages";

import { finishedInRange } from "./overview-counts";
import { reviewLevel } from "./review-levels";
import type { OutcomeScope } from "./review-outcomes";
import { REVIEW_RANGE_DEFS, REVIEW_RANGE_OPTIONS, type ReviewRange } from "./review-range";
import type { PreviousReviewPeriodState, ReviewOverviewState } from "./review-states";
import { ReviewQueueCard } from "./ReviewQueueCard";
import type { ReviewQueueState } from "./ReviewQueueNow";
import type { ReviewTimingState } from "./ReviewTimeCard";
import { WorkspacePracticeCounts } from "./WorkspacePracticeCounts";
import { WorkspaceReviewCalendar } from "./WorkspaceReviewCalendar";

export interface WorkspaceReviewActivityProps {
	workspaceSlug: string;
	range: ReviewRange;
	onRangeChange: (range: ReviewRange) => void;
	scope: OutcomeScope;
	overview: ReviewOverviewState;
	previous: PreviousReviewPeriodState;
	queue: ReviewQueueState;
	timing: ReviewTimingState;
	practices?: readonly Practice[];
	feedbackSupported?: boolean;
}

export function WorkspaceReviewActivity({
	workspaceSlug,
	range,
	onRangeChange,
	scope,
	overview,
	previous,
	queue,
	timing,
	practices,
	feedbackSupported = true,
}: WorkspaceReviewActivityProps) {
	const rangeDef = REVIEW_RANGE_DEFS[range];
	const report = workspaceAdminEntries({ workspaceSlug, isOwner: false })
		.flatMap(({ pages }) => pages)
		.find(({ id }) => id === "practice-reviews")?.link;
	return (
		<>
			<Section title="Review activity">
				<RangeControls
					options={REVIEW_RANGE_OPTIONS}
					range={range}
					onRangeChange={onRangeChange}
					updating={overview.status === "ready" && overview.stale}
				/>
				<ReviewQueueCard
					workspaceSlug={workspaceSlug}
					openReview={(reviewId) => (
						<Link {...report} search={{ range, detail: [detailStackKey(reviewLevel(reviewId))] }} />
					)}
					queue={queue}
					timing={timing}
					showCommentTimes={feedbackSupported}
					finished={finishedInRange(overview, scope)}
					label={rangeDef.label}
					during={rangeDef.during}
				/>
				{overview.status === "error" ? (
					<QueryErrorAlert
						title="We could not load review activity"
						error={overview.error}
						pending={overview.pending}
						onRetry={overview.onRetry}
					/>
				) : (
					<WorkspaceReviewCalendar
						stages={feedbackSupported ? undefined : ["reviews", "results"]}
						state={overview}
						previous={previous}
						previousName={rangeDef.previous}
						scope={scope}
						workspaceSlug={workspaceSlug}
					/>
				)}
			</Section>
			<Section
				title="Practice activity"
				description="Practices that need a look come first, followed by those with the most results."
				actions={
					<Button
						variant="outline"
						size="sm"
						render={<Link {...report} search={{ range }} hash="practice-review-counts" />}
					>
						Open the review overview
					</Button>
				}
			>
				{overview.status !== "error" && (
					<WorkspacePracticeCounts
						feedbackSupported={feedbackSupported}
						state={overview}
						workspaceSlug={workspaceSlug}
						scope={scope}
						practices={practices}
						range={range}
					/>
				)}
			</Section>
		</>
	);
}
