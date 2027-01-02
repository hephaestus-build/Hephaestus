import { createFileRoute } from "@tanstack/react-router";

import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { useSearchState } from "@/lib/search-params";
import { memberEntryLink } from "@/modules/learning/entry/entry-links";
import { pageHead } from "@/modules/platform/navigation/shared/page-title";
import { LearningResourcesPage } from "./LearningResourcesPage";
import { resourcesSearch } from "./resources-search";
import { useLearningResources } from "./use-learning-resources";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/learning/resources/")({
	validateSearch: resourcesSearch,
	remountDeps: ({ params }) => params.workspaceSlug,
	head: pageHead(PAGE_LABELS["learning-resources"]),
	component: LearningResourcesPageRoute,
});

function LearningResourcesPageRoute() {
	const { workspaceSlug } = Route.useParams();
	const { search = "", type } = Route.useSearch();
	const setSearch = useSearchState();
	const state = useLearningResources(workspaceSlug);
	return (
		<LearningResourcesPage
			state={state}
			type={type}
			onTypeChange={(next) => {
				void setSearch((previous) => ({ ...previous, type: next }), { replace: true });
			}}
			search={search}
			onSearchChange={(typed) => {
				void setSearch((previous) => ({ ...previous, search: typed === "" ? undefined : typed }), {
					replace: true,
				});
			}}
			onClear={() => {
				void setSearch(() => ({}), { replace: true });
			}}
			entryLink={memberEntryLink(workspaceSlug)}
		/>
	);
}
