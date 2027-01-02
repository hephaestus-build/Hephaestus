import { createFileRoute } from "@tanstack/react-router";
import { z } from "zod";

import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { useSearchState } from "@/lib/search-params";
import { catalogLinks } from "@/modules/learning/entry/entry-links";
import { useManageList } from "@/modules/learning/entry/use-manage-list";
import { workspaceAdminHead } from "@/modules/platform/navigation/shared/page-title";
import { LearningActivitiesManagePage } from "./LearningActivitiesManagePage";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/learning/activities/")(
	{
		validateSearch: z.object({ search: z.string().optional().catch(undefined) }),
		remountDeps: ({ params }) => params.workspaceSlug,
		head: workspaceAdminHead(PAGE_LABELS["learning-activities-setup"]),
		component: LearningActivitiesManagePageRoute,
	},
);

function LearningActivitiesManagePageRoute() {
	const { workspaceSlug } = Route.useParams();
	const { search = "" } = Route.useSearch();
	const setSearch = useSearchState();
	const list = useManageList(workspaceSlug);
	return (
		<LearningActivitiesManagePage
			{...list}
			{...catalogLinks(workspaceSlug)}
			search={search}
			onSearchChange={(typed) => {
				void setSearch((previous) => ({ ...previous, search: typed === "" ? undefined : typed }), {
					replace: true,
				});
			}}
		/>
	);
}
