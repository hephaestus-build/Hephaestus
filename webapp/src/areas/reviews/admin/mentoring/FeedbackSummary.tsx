import type { ComponentProps } from "react";
import { DeliveryBreakdownCard } from "@/areas/reviews/admin/practice-reviews/DeliveryBreakdownCard";
import { deliveryFailures } from "@/areas/reviews/admin/practice-reviews/overview-counts";
import { ReviewPipeline } from "@/areas/reviews/admin/practice-reviews/ReviewPipeline";
import { FeedbackByPractice } from "./FeedbackByPractice";

import {
	type ReviewRange,
	REVIEW_RANGE_OPTIONS,
	REVIEW_RANGE_DEFS,
} from "@/areas/reviews/admin/practice-reviews/review-range";
import type {
	ReviewOverviewState,
	PreviousReviewPeriodState,
} from "@/areas/reviews/admin/practice-reviews/review-states";
import { Section } from "@/components/patterns/page/Section";
import { RangeControls } from "@/components/patterns/results/RangeControls";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";

type FeedbackSummaryProps = Pick<
	ComponentProps<typeof DeliveryBreakdownCard>,
	"workspaceSlug" | "scope" | "delivered" | "withheld"
> & {
	range: ReviewRange;
	onRangeChange: (range: ReviewRange) => void;
	previous: PreviousReviewPeriodState;
	overview: ReviewOverviewState;
	search: ComponentProps<typeof FeedbackByPractice>["search"];
	activity: ComponentProps<typeof FeedbackByPractice>["state"];
};

export function FeedbackSummary({
	workspaceSlug,
	scope,
	range,
	previous,
	overview,
	delivered,
	withheld,
	search,
	activity,
	onRangeChange,
}: FeedbackSummaryProps) {
	return (
		<>
			<Section title="Review feedback">
				<RangeControls
					options={REVIEW_RANGE_OPTIONS}
					range={range}
					updating={overview.status === "ready" && overview.stale}
					onRangeChange={onRangeChange}
				/>
				{overview.status === "error" && (
					<QueryErrorAlert title="We could not load delivery trends" {...overview} />
				)}
				{overview.status !== "error" && (
					<ReviewPipeline
						stages={["feedback"]}
						workspaceSlug={workspaceSlug}
						scope={scope}
						state={overview}
						previous={previous}
						previousName={REVIEW_RANGE_DEFS[range].previous}
						lastTile={
							<DeliveryBreakdownCard
								workspaceSlug={workspaceSlug}
								scope={scope}
								range={REVIEW_RANGE_DEFS[range]}
								overview={overview}
								delivered={delivered}
								withheld={withheld}
								failedDeliveries={deliveryFailures(scope, overview)}
							/>
						}
					/>
				)}
			</Section>
			<FeedbackByPractice workspaceSlug={workspaceSlug} state={activity} search={search} />
		</>
	);
}
