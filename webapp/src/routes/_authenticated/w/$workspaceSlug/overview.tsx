import { createFileRoute } from "@tanstack/react-router";
import { practiceReviewsSearchSchema } from "@/areas/reviews/admin/practice-reviews/review-levels";
import { PAGE_LABELS } from "@/lib/navigation-labels";

import { requireOverviewAccess } from "./-overview-access";
import { WorkspaceOverviewRoute } from "./-WorkspaceOverviewRoute";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/overview")({
	validateSearch: practiceReviewsSearchSchema,
	staticData: { workspaceAccess: { role: "ADMIN", instanceAdmin: true } },
	head: () => ({ meta: [{ title: `${PAGE_LABELS["workspace-overview"]} · Hephaestus` }] }),
	beforeLoad: requireOverviewAccess,
	component: WorkspaceOverviewRoute,
});
