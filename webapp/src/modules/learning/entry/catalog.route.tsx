import { createFileRoute } from "@tanstack/react-router";

import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { workspaceAdminHead } from "@/modules/platform/navigation/shared/page-title";
import { TakeFromCatalogContainer } from "./TakeFromCatalogContainer";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/learning/catalog")({
	remountDeps: ({ params }) => params.workspaceSlug,
	head: workspaceAdminHead(PAGE_LABELS["learning-catalog"]),
	component: TakeFromCatalogRoute,
});

function TakeFromCatalogRoute() {
	const { workspaceSlug } = Route.useParams();
	return <TakeFromCatalogContainer workspaceSlug={workspaceSlug} />;
}
