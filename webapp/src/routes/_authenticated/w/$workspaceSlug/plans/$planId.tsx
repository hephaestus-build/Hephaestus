import { createFileRoute } from "@tanstack/react-router";
import { z } from "zod";

import { pageHead } from "@/lib/page-title";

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
	return <OwnPlan workspaceSlug={workspaceSlug} planId={planId} step={step} />;
}
