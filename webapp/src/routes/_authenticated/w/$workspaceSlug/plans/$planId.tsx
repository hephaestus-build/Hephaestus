import { createFileRoute } from "@tanstack/react-router";

import { useWorkspaceAccess } from "@/hooks/use-workspace-access";
import { pageHead } from "@/lib/page-title";

import { AdminPlan } from "./-AdminPlan";
import { OwnPlans } from "./-OwnPlans";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/plans/$planId")({
	head: pageHead("Mentoring plan"),
	remountDeps: ({ params }) => params,
	component: PlanRoute,
});

function PlanRoute() {
	const { workspaceSlug, planId } = Route.useParams();
	const { isAdmin, role, isLoading } = useWorkspaceAccess();
	if (isLoading) {
		return null;
	}
	return isAdmin && role !== undefined ? (
		<AdminPlan
			workspaceSlug={workspaceSlug}
			planId={planId}
			own={<OwnPlans workspaceSlug={workspaceSlug} planId={planId} embedded />}
		/>
	) : (
		<OwnPlans workspaceSlug={workspaceSlug} planId={planId} />
	);
}
