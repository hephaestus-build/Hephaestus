import { createFileRoute } from "@tanstack/react-router";
import { z } from "zod";

import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { useSearchState } from "@/lib/search-params";
import { catalogLinks } from "@/modules/learning/entry/entry-links";
import { useManageList } from "@/modules/learning/entry/use-manage-list";
import { workspaceAdminHead } from "@/modules/platform/navigation/shared/page-title";
import { LearningOutcomesManagePage } from "./LearningOutcomesManagePage";
import { useOutcomeWrites } from "./use-outcome-writes";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/learning/outcomes/")({
	validateSearch: z.object({ search: z.string().optional().catch(undefined) }),
	remountDeps: ({ params }) => params.workspaceSlug,
	head: workspaceAdminHead(PAGE_LABELS["learning-outcomes-setup"]),
	component: LearningOutcomesManagePageRoute,
});

function LearningOutcomesManagePageRoute() {
	const { workspaceSlug } = Route.useParams();
	const { search = "" } = Route.useSearch();
	const setSearch = useSearchState();
	const { state, ...list } = useManageList(workspaceSlug);
	const { inChosenOrder, ...writes } = useOutcomeWrites(workspaceSlug);
	return (
		<LearningOutcomesManagePage
			{...list}
			{...catalogLinks(workspaceSlug)}
			{...writes}
			state={state.status === "ready" ? { ...state, entries: inChosenOrder(state.entries) } : state}
			search={search}
			onSearchChange={(typed) => {
				void setSearch((previous) => ({ ...previous, search: typed === "" ? undefined : typed }), {
					replace: true,
				});
			}}
		/>
	);
}
