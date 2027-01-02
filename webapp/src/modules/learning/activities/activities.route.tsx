import { createFileRoute } from "@tanstack/react-router";
import { z } from "zod";

import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { useSearchState } from "@/lib/search-params";
import { memberEntryLink } from "@/modules/learning/entry/entry-links";
import { pageHead } from "@/modules/platform/navigation/shared/page-title";
import { LearningActivitiesPage } from "./LearningActivitiesPage";
import { useLearningActivities } from "./use-learning-activities";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/learning/activities/")({
	validateSearch: z.object({ search: z.string().optional().catch(undefined) }),
	remountDeps: ({ params }) => params.workspaceSlug,
	head: pageHead(PAGE_LABELS["learning-activities"]),
	component: LearningActivitiesPageRoute,
});

function LearningActivitiesPageRoute() {
	const { workspaceSlug } = Route.useParams();
	const { search = "" } = Route.useSearch();
	const setSearch = useSearchState();
	const state = useLearningActivities(workspaceSlug);
	return (
		<LearningActivitiesPage
			state={state}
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
