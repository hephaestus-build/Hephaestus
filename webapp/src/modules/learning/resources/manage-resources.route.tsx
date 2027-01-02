import { createFileRoute } from "@tanstack/react-router";

import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { useSearchState } from "@/lib/search-params";
import { catalogLinks } from "@/modules/learning/entry/entry-links";
import { useManageList } from "@/modules/learning/entry/use-manage-list";
import { workspaceAdminHead } from "@/modules/platform/navigation/shared/page-title";
import { LearningResourcesManagePage } from "./LearningResourcesManagePage";
import { resourcesSearch } from "./resources-search";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/learning/resources/")({
	validateSearch: resourcesSearch,
	remountDeps: ({ params }) => params.workspaceSlug,
	head: workspaceAdminHead(PAGE_LABELS["learning-resources-setup"]),
	component: LearningResourcesManagePageRoute,
});

function LearningResourcesManagePageRoute() {
	const { workspaceSlug } = Route.useParams();
	const { search = "", type } = Route.useSearch();
	const setSearch = useSearchState();
	const list = useManageList(workspaceSlug);
	return (
		<LearningResourcesManagePage
			{...list}
			{...catalogLinks(workspaceSlug)}
			type={type}
			onTypeChange={(next) => {
				void setSearch((previous) => ({ ...previous, type: next }), { replace: true });
			}}
			onClear={() => {
				void setSearch(() => ({}), { replace: true });
			}}
			search={search}
			onSearchChange={(typed) => {
				void setSearch((previous) => ({ ...previous, search: typed === "" ? undefined : typed }), {
					replace: true,
				});
			}}
		/>
	);
}
