import { createFileRoute, redirect } from "@tanstack/react-router";
import { z } from "zod";
import { practiceReviewsSearchSchema } from "@/areas/reviews/admin/practice-reviews/review-levels";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { hasMinimumWorkspaceRole } from "@/lib/workspace-roles";
import { resolveWorkspaceMembership } from "@/runtime/auth/guard";

import { WorkspaceOverviewRoute } from "./-WorkspaceOverviewRoute";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/overview")({
	validateSearch: practiceReviewsSearchSchema.extend({
		bucket: z.number().int().nonnegative().optional().catch(undefined),
	}),
	staticData: { workspaceAccess: { role: "ADMIN", instanceAdmin: true } },
	head: () => ({ meta: [{ title: `${PAGE_LABELS["workspace-overview"]} · Hephaestus` }] }),
	beforeLoad: async ({ context, params }) => {
		if (context.administrationWorkspace !== undefined) {
			return { overviewMember: false };
		}
		const membership = await resolveWorkspaceMembership(context.queryClient, params.workspaceSlug);
		if (!hasMinimumWorkspaceRole(membership?.role, "ADMIN")) {
			throw redirect({ to: "/w/$workspaceSlug", params, replace: true });
		}
		return { overviewMember: true };
	},
	component: WorkspaceOverviewRoute,
});
