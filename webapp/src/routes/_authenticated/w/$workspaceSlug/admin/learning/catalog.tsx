import { createFileRoute } from "@tanstack/react-router";

import { TakeFromCatalogContainer } from "@/areas/learning/material/manage/TakeFromCatalogContainer";
import { workspaceAdminHead } from "@/modules/platform/navigation/shared/page-title";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/learning/catalog")({
	remountDeps: ({ params }) => params.workspaceSlug,
	head: workspaceAdminHead("Take from the catalog"),
	component: TakeFromCatalogRoute,
});

function TakeFromCatalogRoute() {
	const { workspaceSlug } = Route.useParams();
	return <TakeFromCatalogContainer workspaceSlug={workspaceSlug} />;
}
