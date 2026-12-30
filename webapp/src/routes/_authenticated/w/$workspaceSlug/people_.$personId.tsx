import { createFileRoute, notFound } from "@tanstack/react-router";
import { peopleSearch } from "@/areas/workspaces/people/people-address";
import { pageHead } from "@/lib/page-title";
import { PeopleScreen } from "./-PeopleScreen";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/people_/$personId")({
	validateSearch: peopleSearch,
	beforeLoad: ({ context, params }) => {
		if (!context.workspace || params.personId.length > 512) {
			throw notFound();
		}
	},
	head: pageHead("Person"),
	component: PersonPage,
});
function PersonPage() {
	const { workspaceSlug, personId } = Route.useParams();
	const search = Route.useSearch();
	return <PeopleScreen workspaceSlug={workspaceSlug} person={personId} search={search} />;
}
