import { Section } from "@/components/patterns/page/Section";
import {
	DeliveredFeedbackCard,
	type DeliveredFeedbackCardProps,
} from "@/modules/mentoring/conversations/feedback/delivery/DeliveredFeedbackCard";
import type { OverviewSectionFigures } from "@/modules/reviews/history/overview-section";
import { ReviewPipeline } from "@/modules/reviews/history/ReviewPipeline";

import { FEEDBACK_STAGE } from "./feedback-stage";

const STAGES = [FEEDBACK_STAGE];

export interface DeliveryOverviewProps
	extends OverviewSectionFigures, Pick<DeliveredFeedbackCardProps, "delivered"> {}

/** The feedback of the range that reached the work: how much there is, and in which tool. */
export function DeliveryOverview({
	workspaceSlug,
	range,
	scope,
	overview,
	previous,
	delivered,
}: DeliveryOverviewProps) {
	return (
		<Section
			title="Delivery"
			size="lg"
			description={range.label}
			foldKey="practice-reviews-overview:delivery"
		>
			<ReviewPipeline
				aria-label="Delivery"
				workspaceSlug={workspaceSlug}
				state={overview}
				previous={previous}
				previousName={range.previous}
				scope={scope}
				stages={STAGES}
				lastTile={
					<DeliveredFeedbackCard
						workspaceSlug={workspaceSlug}
						scope={scope}
						range={range}
						overview={overview}
						delivered={delivered}
					/>
				}
			/>
		</Section>
	);
}
