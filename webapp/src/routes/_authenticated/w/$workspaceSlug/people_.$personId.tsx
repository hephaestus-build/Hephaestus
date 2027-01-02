import { createFileRoute, notFound } from "@tanstack/react-router";
import { peopleSearch } from "@/areas/organizations/membership/people/people-address";
import { pageHead } from "@/modules/platform/navigation/shared/page-title";
import { PeopleScreen } from "./-PeopleScreen";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/people_/$personId")({
	validateSearch: peopleSearch,
	beforeLoad: ({ params }) => {
		if (params.personId.length > 512) {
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
