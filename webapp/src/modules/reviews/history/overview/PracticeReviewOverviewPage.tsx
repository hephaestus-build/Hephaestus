import type { ReactNode } from "react";

import { UTC_DAYS_NOTE } from "@/components/patterns/metrics/time-buckets";
import { Section } from "@/components/patterns/page/Section";
import { RangeControls } from "@/components/patterns/results/RangeControls";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import {
	REVIEW_RANGE_DEFS,
	type ReviewRange,
	REVIEW_RANGE_OPTIONS,
} from "@/modules/reviews/history/overview/review-range";

import type {
	OverviewSectionFigures,
	PreviousReviewPeriodState,
} from "@/modules/reviews/history/overview-section";
import { REVIEW_STAGES } from "@/modules/reviews/history/pipeline-stages";
import type { CurrentPractice } from "@/modules/reviews/history/practice-facet";
import { ReviewPipeline } from "@/modules/reviews/history/ReviewPipeline";
import type { OutcomeScope } from "@/modules/reviews/history/shared/review-list-target";
import type { ReviewOverviewState } from "@/modules/reviews/history/shared/review-states";
import { finishedInRange } from "./overview-counts";
import { type PracticeCountsFilter, PracticeCountsTable } from "./PracticeCountsTable";
import { ReviewQueueCard } from "./ReviewQueueCard";
import type { ReviewQueueState } from "./ReviewQueueNow";
import type { ReviewTimingState } from "./ReviewTimeCard";

/** The overview's long sections fold, each remembered per viewer. */
const OVERVIEW_FOLD = "practice-reviews-overview:";

export interface PracticeReviewOverviewPageProps {
	workspaceSlug: string;
	range: ReviewRange;
	onRangeChange: (range: ReviewRange) => void;
	/** The range as the lists' day filters, so every count opens the rows it counts. */
	scope: OutcomeScope;
	overview: ReviewOverviewState;
	/** The period before the range, which the stages' totals are set against. */
	previous: PreviousReviewPeriodState;
	/** Draws what became of the feedback, from the figures of the overview. */
	renderDelivery: (figures: OverviewSectionFigures) => ReactNode;
	/** How long the range's reviews took, read apart from the overview. */
	timing: ReviewTimingState;
	/** The queue as it stands now, whatever the range, above the review time. */
	queue: ReviewQueueState;
	/** The workspace's practices, for how many recorded nothing; absent while they load. */
	practices: readonly CurrentPractice[] | undefined;
	/** Leads the page: whatever stops reviews from running. */
	banner?: ReactNode;
	/** The Practices table's filters, as the route keeps them in the URL. */
	practicesFilter?: PracticeCountsFilter;
}

/**
 * The home of Practice reviews, in the order an admin's questions come: can reviews run, what is in the
 * queue and how long reviews take, what the reviews did, what reached the developers, and which
 * practices did it. Each area is a few cards, each card one question. The range heads the
 * page because it governs everything below it except what the queue holds now, which is read as it
 * stands and says so.
 */
export function PracticeReviewOverviewPage({
	workspaceSlug,
	range,
	onRangeChange,
	scope,
	overview,
	previous,
	renderDelivery,
	timing,
	queue,
	practices,
	banner,
	practicesFilter,
}: PracticeReviewOverviewPageProps) {
	const rangeDef = REVIEW_RANGE_DEFS[range];
	const finished = finishedInRange(overview, scope);
	return (
		<div className="space-y-10">
			<div className="space-y-4">
				<div className="flex flex-wrap items-center gap-x-3 gap-y-1">
					<RangeControls
						options={REVIEW_RANGE_OPTIONS}
						range={range}
						onRangeChange={onRangeChange}
						updating={overview.status === "ready" && overview.stale}
					/>
					<p className="text-xs text-muted-foreground">{UTC_DAYS_NOTE}</p>
				</div>
				{banner}
			</div>
			<Section
				title="Queue"
				size="lg"
				foldKey={`${OVERVIEW_FOLD}queue`}
				description={`Current queue, completed reviews and review times ${rangeDef.during}.`}
			>
				<ReviewQueueCard
					workspaceSlug={workspaceSlug}
					queue={queue}
					timing={timing}
					finished={finished}
					label={rangeDef.label}
					during={rangeDef.during}
				/>
			</Section>
			<Section
				title="What the reviews did"
				size="lg"
				description={rangeDef.label}
				// The overview's failure is said only here, so a fold never hides it or its retry.
				foldKey={overview.status === "error" ? undefined : `${OVERVIEW_FOLD}what-the-reviews-did`}
			>
				{overview.status === "error" ? (
					<QueryErrorAlert
						error={overview.error}
						title="We could not load what the reviews did"
						pending={overview.pending}
						onRetry={overview.onRetry}
					/>
				) : (
					<ReviewPipeline
						workspaceSlug={workspaceSlug}
						state={overview}
						previous={previous}
						previousName={rangeDef.previous}
						scope={scope}
						stages={REVIEW_STAGES}
					/>
				)}
			</Section>
			{/* Delivery counts from the overview too: its failure is said once, above. */}
			{overview.status !== "error" &&
				renderDelivery({ workspaceSlug, range: rangeDef, scope, overview, previous })}
			{overview.status !== "error" && (
				<Section
					title="Practices"
					size="lg"
					foldKey={`${OVERVIEW_FOLD}practices`}
					description={`Practice outcomes ${rangeDef.during}. Personal reviews are excluded.`}
				>
					<PracticeCountsTable
						workspaceSlug={workspaceSlug}
						state={overview}
						practices={practices}
						filter={practicesFilter}
					/>
				</Section>
			)}
		</div>
	);
}
