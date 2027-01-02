import { createFileRoute, Link, useNavigate } from "@tanstack/react-router";

import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { useSearchState } from "@/lib/search-params";
import { instanceAdminHead } from "@/modules/platform/navigation/shared/page-title";

import { learningCatalogSearch } from "./learning-catalog-search";
import { LearningCatalogPage } from "./LearningCatalogPage";
import { useCatalogList } from "./use-catalog-list";

export const Route = createFileRoute("/_authenticated/admin/learning-catalog/")({
	validateSearch: learningCatalogSearch,
	head: instanceAdminHead(PAGE_LABELS["instance-learning-catalog"]),
	component: LearningCatalogRoute,
});

function LearningCatalogRoute() {
	const { search = "" } = Route.useSearch();
	const setSearch = useSearchState();
	const navigate = useNavigate();
	return (
		<LearningCatalogPage
			{...useCatalogList()}
			search={search}
			onSearchChange={(typed) => {
				void setSearch((previous) => ({ ...previous, search: typed === "" ? undefined : typed }), {
					replace: true,
				});
			}}
			entryLink={({ key }) => <Link to="/admin/learning-catalog/$key" params={{ key }} />}
			onAdd={async ({ type, key, name }) => {
				await navigate({
					to: "/admin/learning-catalog/$key",
					params: { key },
					search: { add: type, name },
				});
				return true;
			}}
		/>
	);
}
