import { createFileRoute } from "@tanstack/react-router";

import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { chosenIn, peopleSearch } from "@/modules/context/entities/people/people-address";
import { pageHead } from "@/modules/platform/navigation/shared/page-title";

import { preloadPeople } from "./-people-read";
import { PeopleScreen } from "./-PeopleScreen";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/people")({
	validateSearch: peopleSearch,
	head: pageHead(PAGE_LABELS.teams),
	codeSplitGroupings: [["loader"], ["component"], ["errorComponent"], ["notFoundComponent"]],
	loaderDeps: ({ search }) => ({
		narrowed: chosenIn(search) !== undefined || search.show !== undefined,
		q: search.q,
	}),
	loader: ({ context, params: { workspaceSlug }, deps, preload }) => {
		if (context.workspace && preload) {
			void preloadPeople(context.queryClient, workspaceSlug, deps.narrowed, deps.q);
		}
	},
	component: Directory,
});
function Directory() {
	const { workspaceSlug } = Route.useParams();
	const search = Route.useSearch();
	return <PeopleScreen workspaceSlug={workspaceSlug} search={search} />;
}
