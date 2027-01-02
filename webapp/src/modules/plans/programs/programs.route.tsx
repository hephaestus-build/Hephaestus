import { createFileRoute, useNavigate } from "@tanstack/react-router";

import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { workspaceAdminHead } from "@/modules/platform/navigation/shared/page-title";
import { ProgramsPage } from "./ProgramsPage";
import { usePrograms } from "./use-programs";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/plans/programs/")({
	head: workspaceAdminHead(PAGE_LABELS.programs),
	component: ProgramsRoute,
});

function ProgramsRoute() {
	const { workspaceSlug } = Route.useParams();
	const navigate = useNavigate();
	const programs = usePrograms(workspaceSlug, async (programId) =>
		navigate({
			to: "/w/$workspaceSlug/admin/plans/programs/$programId",
			params: { workspaceSlug, programId },
		}),
	);
	return <ProgramsPage workspaceSlug={workspaceSlug} {...programs} />;
}
