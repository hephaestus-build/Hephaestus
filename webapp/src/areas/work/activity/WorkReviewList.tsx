import type { ReactNode } from "react";

import type { ResultOutcome, ReviewStatus } from "@/api/types.gen";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import { OutcomeStrip } from "@/components/practice-vocabulary/OutcomeStrip";
import { OWN_REVIEW_STATUS_DEFS } from "@/components/practice-vocabulary/review-status-defs";
import { formatDateTime } from "@/lib/dates";
import type { PanelState } from "@/lib/panel-state";

export interface WorkReview {
	reviewId: string;
	itemId: string;
	label: string;
	at: Date;
	status: ReviewStatus;
	outcomes: readonly ResultOutcome[];
}

interface WorkReviewListProps {
	state: PanelState<{ reviews: readonly WorkReview[]; hasMore: boolean }>;
	reviewLink: (review: WorkReview) => ReactNode;
	allReviews: ReactNode;
}

export function WorkReviewList({ state, reviewLink, allReviews }: WorkReviewListProps) {
	return (
		<Section title="Reviews of your work">
			{state.status === "loading" && <p role="status">Loading your reviews…</p>}
			{state.status === "error" && (
				<QueryErrorAlert
					title="We could not load your reviews"
					error={state.error}
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			)}
			{state.status === "ready" &&
				(state.reviews.length === 0 ? (
					<p className="text-sm text-muted-foreground">No reviews of your work yet.</p>
				) : (
					<>
						<ul className="divide-y rounded-lg border px-4">
							{state.reviews.map((review) => (
								<li key={review.reviewId} className="space-y-3 py-3">
									<div className="flex flex-wrap items-start justify-between gap-2">
										<div className="space-y-1">
											{reviewLink(review)}
											<time
												className="block text-sm text-muted-foreground"
												dateTime={review.at.toISOString()}
											>
												{formatDateTime(review.at)}
											</time>
										</div>
										<StatusBadge def={definitionFor(OWN_REVIEW_STATUS_DEFS, review.status)} />
									</div>
									{review.outcomes.length > 0 && (
										<OutcomeStrip
											label="Practice outcomes"
											slots={Object.entries(OUTCOME_DEFS).map(([key, def]) => ({
												key,
												def,
												count: review.outcomes.filter((outcome) => outcome === key).length,
											}))}
										/>
									)}
								</li>
							))}
						</ul>
						{state.hasMore && allReviews}
					</>
				))}
			<p className="text-sm text-muted-foreground">
				Hephaestus counts project activity from GitHub and GitLab. Documents appear here with their
				reviews.
			</p>
		</Section>
	);
}
