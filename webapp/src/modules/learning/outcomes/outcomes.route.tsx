import { createFileRoute } from "@tanstack/react-router";
import { z } from "zod";

import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { useSearchState } from "@/lib/search-params";
import { memberEntryLink } from "@/modules/learning/entry/entry-links";
import { useOutcomeFocus } from "@/modules/plans/goals/use-outcome-focus";
import { pageHead } from "@/modules/platform/navigation/shared/page-title";
import { LearningOutcomesPage } from "./LearningOutcomesPage";
import { useLearningOutcomes } from "./use-learning-outcomes";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/learning/outcomes/")({
	validateSearch: z.object({ search: z.string().optional().catch(undefined) }),
	remountDeps: ({ params }) => params.workspaceSlug,
	head: pageHead(PAGE_LABELS["learning-outcomes"]),
	component: LearningOutcomesPageRoute,
});

function LearningOutcomesPageRoute() {
	const { workspaceSlug } = Route.useParams();
	const { search = "" } = Route.useSearch();
	const setSearch = useSearchState();
	const state = useLearningOutcomes(workspaceSlug);
	const { inFocus } = useOutcomeFocus(workspaceSlug);
	return (
		<LearningOutcomesPage
			state={state}
			inFocus={new Set(inFocus.keys())}
			search={search}
			onSearchChange={(typed) => {
				void setSearch((previous) => ({ ...previous, search: typed === "" ? undefined : typed }), {
					replace: true,
				});
			}}
			entryLink={memberEntryLink(workspaceSlug)}
		/>
	);
}
