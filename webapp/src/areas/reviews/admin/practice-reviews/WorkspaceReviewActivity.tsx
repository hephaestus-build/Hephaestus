import { Link } from "@tanstack/react-router";
import type { ProviderType } from "@/lib/provider/provider-terms";

import type { Practice } from "@/api/types.gen";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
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
	provider?: ProviderType;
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
	provider,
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
			<Section
				title="Review activity"
				actions={
					<RangeControls
						options={REVIEW_RANGE_OPTIONS}
						range={range}
						onRangeChange={onRangeChange}
						updating={overview.status === "ready" && overview.stale}
					/>
				}
			>
				<ReviewQueueCard
					workspaceSlug={workspaceSlug}
					openReview={(reviewId) => <DetailStackLink entry={reviewLevel(reviewId)} single />}
					queue={queue}
					timing={timing}
					showCommentTimes={feedbackSupported}
					finished={finishedInRange(overview, scope)}
					label="Review time"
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
						provider={provider}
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
				title="Results by practice"
				description={`${rangeDef.label} · Practices with flagged results come first.`}
				actions={
					<Button
						variant="outline"
						size="sm"
						render={<Link {...report} search={{ range }} hash="practice-review-counts" />}
					>
						All practice figures
					</Button>
				}
			>
				{overview.status === "error" ? (
					<QueryErrorAlert
						title="We could not load practice activity"
						error={overview.error}
						pending={overview.pending}
						onRetry={overview.onRetry}
					/>
				) : (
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
