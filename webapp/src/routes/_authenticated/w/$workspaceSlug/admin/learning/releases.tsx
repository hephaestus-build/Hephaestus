import { createFileRoute } from "@tanstack/react-router";
import { z } from "zod";

import { LearningReleasesContainer } from "@/areas/learning/material/manage/LearningReleasesContainer";
import { workspaceAdminHead } from "@/modules/platform/navigation/shared/page-title";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/learning/releases")({
	validateSearch: z.object({ entry: z.string().optional().catch(undefined) }),
	remountDeps: ({ params }) => params.workspaceSlug,
	head: workspaceAdminHead("New texts of the catalog"),
	component: LearningReleasesRoute,
});

function LearningReleasesRoute() {
	const { workspaceSlug } = Route.useParams();
	const { entry } = Route.useSearch();
	return <LearningReleasesContainer workspaceSlug={workspaceSlug} openKey={entry} />;
}
