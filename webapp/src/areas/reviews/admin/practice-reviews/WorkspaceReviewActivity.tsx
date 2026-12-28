import { Link } from "@tanstack/react-router";

import type { Practice } from "@/api/types.gen";
import { Section } from "@/components/patterns/page/Section";
import { RangeControls } from "@/components/patterns/results/RangeControls";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { workspaceAdminEntries } from "@/lib/commands/admin-pages";

import { finishedInRange } from "./overview-counts";
import { PracticeCountsTable } from "./PracticeCountsTable";
import type { OutcomeScope } from "./review-outcomes";
import { REVIEW_RANGE_DEFS, REVIEW_RANGE_OPTIONS, type ReviewRange } from "./review-range";
import type { PreviousReviewPeriodState, ReviewOverviewState } from "./review-states";
import { ReviewPipeline } from "./ReviewPipeline";
import { ReviewQueueCard } from "./ReviewQueueCard";
import type { ReviewQueueState } from "./ReviewQueueNow";
import type { ReviewTimingState } from "./ReviewTimeCard";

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
					queue={queue}
					timing={timing}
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
					<ReviewPipeline
						aria-label="Review activity by date"
						layout="calendar"
						state={overview}
						previous={previous}
						previousName={rangeDef.previous}
						scope={scope}
						workspaceSlug={workspaceSlug}
					/>
				)}
			</Section>
			<Section
				title="Practices that need a look"
				actions={
					<Button variant="outline" size="sm" render={<Link {...report} search={{ range }} />}>
						Open the review overview
					</Button>
				}
			>
				{overview.status !== "error" && (
					<PracticeCountsTable
						state={overview}
						workspaceSlug={workspaceSlug}
						scope={scope}
						practices={practices}
						summary
					/>
				)}
			</Section>
		</>
	);
}
