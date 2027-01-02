import { Section } from "@/components/patterns/page/Section";

import {
	DeliveryBreakdownCard,
	type DeliveryBreakdownCardProps,
} from "@/modules/mentoring/conversations/feedback/delivery/DeliveryBreakdownCard";
import { deliveryFailures } from "@/modules/mentoring/conversations/feedback/delivery/feedback-outcomes";
import type { OverviewSectionFigures } from "@/modules/reviews/history/overview-section";
import { ReviewPipeline } from "@/modules/reviews/history/ReviewPipeline";

import { FEEDBACK_STAGE } from "./feedback-stage";

const STAGES = [FEEDBACK_STAGE];

export interface DeliveryOverviewProps
	extends OverviewSectionFigures, Pick<DeliveryBreakdownCardProps, "delivered" | "withheld"> {}

/** What became of the feedback of the range: how much there is, where it went and why some did not. */
export function DeliveryOverview({
	workspaceSlug,
	range,
	scope,
	overview,
	previous,
	delivered,
	withheld,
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
					<DeliveryBreakdownCard
						workspaceSlug={workspaceSlug}
						scope={scope}
						range={range}
						overview={overview}
						delivered={delivered}
						withheld={withheld}
						failedDeliveries={deliveryFailures(scope, overview)}
					/>
				}
			/>
		</Section>
	);
}
