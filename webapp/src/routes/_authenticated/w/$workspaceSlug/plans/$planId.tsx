import { createFileRoute } from "@tanstack/react-router";
import { z } from "zod";

import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Skeleton } from "@/components/ui/skeleton";
import { useWorkspaceAccess } from "@/hooks/use-workspace-access";
import { pageHead } from "@/lib/page-title";

import { AdminPlan } from "./-AdminPlan";
import { OwnPlan } from "./-OwnPlan";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/plans/$planId")({
	validateSearch: z.object({ step: z.string().max(64).optional().catch(undefined) }),
	head: pageHead("Mentoring plan"),
	remountDeps: ({ params }) => params,
	component: PlanRoute,
});

function PlanRoute() {
	const { workspaceSlug, planId } = Route.useParams();
	const { step } = Route.useSearch();
	const { isAdmin, role, isLoading } = useWorkspaceAccess();
	if (isLoading) {
		return (
			<PageLayout width="focused">
				<PageHeader title="Mentoring plan" />
				<Skeleton className="h-28 w-full" />
			</PageLayout>
		);
	}
	return isAdmin && role !== undefined ? (
		<AdminPlan
			workspaceSlug={workspaceSlug}
			planId={planId}
			own={<OwnPlan workspaceSlug={workspaceSlug} planId={planId} step={step} embedded />}
		/>
	) : (
		<OwnPlan workspaceSlug={workspaceSlug} planId={planId} step={step} />
	);
}
