import { useQuery } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";

import { reviewSettingsOptions } from "@/modules/reviews/triggers/review-settings-cache";
import { PracticeReviewsContainer } from "@/modules/reviews/workflows/PracticeReviewsContainer";
import type { PracticeReviewsSectionProps } from "@/modules/reviews/workflows/PracticeReviewsSection";

export const Route = createFileRoute(
	"/_authenticated/w/$workspaceSlug/admin/learning/resources/$key/",
)({
	component: PracticeReviewsRoute,
});

/** What Reviews adds to the Manage page of a practice, which belongs to Learning. */
function PracticeReviewsRoute() {
	const { workspaceSlug, key } = Route.useParams();
	const { data: settings } = useQuery(reviewSettingsOptions(workspaceSlug));

	let offFor: PracticeReviewsSectionProps["offFor"];
	if (settings?.offForOrganization === true) {
		offFor = "organization";
	} else if (settings?.on === false) {
		offFor = "workspace";
	}

	return (
		<PracticeReviewsContainer workspaceSlug={workspaceSlug} practiceKey={key} offFor={offFor} />
	);
}
