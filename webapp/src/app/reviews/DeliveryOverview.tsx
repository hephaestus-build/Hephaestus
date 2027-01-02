import { Section } from "@/components/patterns/page/Section";

import {
	DeliveryBreakdownCard,
	type DeliveryBreakdownCardProps,
} from "@/areas/reviews/runs/admin/DeliveryBreakdownCard";
import { deliveryFailures } from "@/areas/reviews/runs/admin/feedback-outcomes";
import type { OverviewSectionFigures } from "@/areas/reviews/runs/admin/overview-section";
import { ReviewPipeline } from "@/areas/reviews/runs/admin/ReviewPipeline";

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
