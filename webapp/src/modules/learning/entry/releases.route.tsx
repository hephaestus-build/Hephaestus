import { createFileRoute } from "@tanstack/react-router";
import { z } from "zod";

import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { workspaceAdminHead } from "@/modules/platform/navigation/shared/page-title";
import { LearningReleasesContainer } from "./LearningReleasesContainer";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/learning/releases")({
	validateSearch: z.object({ entry: z.string().optional().catch(undefined) }),
	remountDeps: ({ params }) => params.workspaceSlug,
	head: workspaceAdminHead(PAGE_LABELS["learning-releases"]),
	component: LearningReleasesRoute,
});

function LearningReleasesRoute() {
	const { workspaceSlug } = Route.useParams();
	const { entry } = Route.useSearch();
	return <LearningReleasesContainer workspaceSlug={workspaceSlug} openKey={entry} />;
}
