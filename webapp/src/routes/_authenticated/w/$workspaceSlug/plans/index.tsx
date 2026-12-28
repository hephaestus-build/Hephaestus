import { createFileRoute } from "@tanstack/react-router";

import { useWorkspaceAccess } from "@/hooks/use-workspace-access";
import { pageHead } from "@/lib/page-title";

import { AdminPlans } from "./-AdminPlans";
import { OwnPlans } from "./-OwnPlans";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/plans/")({
	head: pageHead("Mentoring plans"),
	component: PlansRoute,
});

function PlansRoute() {
	const { workspaceSlug } = Route.useParams();
	const { isAdmin, role, isLoading } = useWorkspaceAccess();
	if (isLoading) {
		return null;
	}
	return isAdmin && role !== undefined ? (
		<AdminPlans workspaceSlug={workspaceSlug} />
	) : (
		<OwnPlans workspaceSlug={workspaceSlug} />
	);
}
