import { createFileRoute } from "@tanstack/react-router";
import { z } from "zod";

import { LearningManageContainer } from "@/areas/learning/material/manage/LearningManageContainer";
import { useSearchState } from "@/lib/search-params";
import { workspaceAdminHead } from "@/modules/platform/navigation/shared/page-title";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/learning/")({
	validateSearch: z.object({ name: z.string().optional().catch(undefined) }),
	remountDeps: ({ params }) => params.workspaceSlug,
	head: workspaceAdminHead("Learning"),
	component: LearningManageRoute,
});

function LearningManageRoute() {
	const { workspaceSlug } = Route.useParams();
	const { name = "" } = Route.useSearch();
	const setSearch = useSearchState();
	return (
		<LearningManageContainer
			workspaceSlug={workspaceSlug}
			nameFilter={name}
			onNameFilterChange={(typed) => {
				void setSearch((previous) => ({ ...previous, name: typed === "" ? undefined : typed }), {
					replace: true,
				});
			}}
		/>
	);
}
