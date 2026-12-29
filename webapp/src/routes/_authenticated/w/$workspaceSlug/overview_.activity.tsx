import { createFileRoute } from "@tanstack/react-router";
import { z } from "zod";

import { practiceReviewsSearchSchema } from "@/areas/reviews/admin/practice-reviews/review-levels";

import { requireOverviewAccess } from "./-overview-access";
import { WorkspaceActivityRoute } from "./-WorkspaceActivityRoute";

const day = z.iso.date().optional().catch(undefined);

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/overview_/activity")({
	/** `from` and `to` are the selected UTC days. The range says which days the page shows. */
	validateSearch: practiceReviewsSearchSchema.extend({ from: day, to: day }),
	staticData: { workspaceAccess: { role: "ADMIN", instanceAdmin: true } },
	head: () => ({ meta: [{ title: "Activity · Hephaestus" }] }),
	beforeLoad: requireOverviewAccess,
	component: WorkspaceActivityRoute,
});
