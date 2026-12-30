import { createFileRoute } from "@tanstack/react-router";
import { getWorkPlacesOptions } from "@/api/@tanstack/react-query.gen";
import { peopleSearch } from "@/areas/workspaces/people/people-address";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { pageHead } from "@/lib/page-title";
import { prefetchPageRead } from "@/runtime/tanstack-query/prefetch-page-read";
import { peopleRead } from "./-people-read";
import { PeopleScreen } from "./-PeopleScreen";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/people")({
	validateSearch: peopleSearch,
	head: pageHead(PAGE_LABELS.teams),
	codeSplitGroupings: [["loader"], ["component"], ["errorComponent"], ["notFoundComponent"]],
	loaderDeps: ({ search: { where, q } }) => ({ where, q }),
	loader: ({ context, params: { workspaceSlug }, deps, preload }) => {
		if (context.workspace) {
			prefetchPageRead(context.queryClient, getWorkPlacesOptions({ path: { workspaceSlug } }));
			if (preload) {
				void context.queryClient
					.infiniteQuery(peopleRead(workspaceSlug, deps.where, deps.q))
					.catch(() => undefined);
			}
		}
	},
	component: Directory,
});
function Directory() {
	const { workspaceSlug } = Route.useParams();
	const search = Route.useSearch();
	return <PeopleScreen workspaceSlug={workspaceSlug} search={search} />;
}
