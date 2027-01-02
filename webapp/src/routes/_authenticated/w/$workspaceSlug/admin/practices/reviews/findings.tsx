import { createFileRoute } from "@tanstack/react-router";

import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { OpenFindingsContainer } from "@/modules/reviews/checks/OpenFindingsContainer";
import { ALL_WORK, unscopedSearchSchema } from "@/modules/reviews/history/lists/review-search";
import { practiceReviewsHead } from "@/modules/reviews/history/review-levels";

export const Route = createFileRoute(
	"/_authenticated/w/$workspaceSlug/admin/practices/reviews/findings",
)({
	validateSearch: unscopedSearchSchema,
	head: practiceReviewsHead(PAGE_LABELS["review-findings"]),
	component: FindingsRoute,
});

function FindingsRoute() {
	const { workspaceSlug } = Route.useParams();
	return (
		<div className="max-w-3xl space-y-4">
			<p className="max-w-prose text-sm text-muted-foreground">
				Each Finding of the last {ALL_WORK.days} days that still counts, for the work that you can
				open.
			</p>
			<OpenFindingsContainer workspaceSlug={workspaceSlug} about="all work" {...ALL_WORK} />
		</div>
	);
}
