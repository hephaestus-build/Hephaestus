import { createFileRoute, redirect } from "@tanstack/react-router";

import { PAGE_LABELS } from "@/lib/navigation-labels";
import { workspaceAdminHead } from "@/lib/page-title";
import { hasMinimumWorkspaceRole } from "@/lib/workspace-roles";
import { resolveWorkspaceMembership } from "@/runtime/auth/guard";

import { AdminPlans } from "./-AdminPlans";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/plans/")({
	head: workspaceAdminHead(PAGE_LABELS["mentoring-plans"]),
	beforeLoad: async ({ context, params }) => {
		const membership = await resolveWorkspaceMembership(context.queryClient, params.workspaceSlug);
		if (!hasMinimumWorkspaceRole(membership?.role, "ADMIN")) {
			throw redirect({ to: "/home/plans", replace: true });
		}
	},
	component: PlansRoute,
});

function PlansRoute() {
	const { workspaceSlug } = Route.useParams();
	return <AdminPlans workspaceSlug={workspaceSlug} />;
}
