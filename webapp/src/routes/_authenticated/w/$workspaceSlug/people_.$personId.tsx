import { createFileRoute, notFound } from "@tanstack/react-router";
import { PageBack } from "@/components/patterns/details/PageBack";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { entryLabel } from "@/lib/navigation-labels";
import { pageHead } from "@/lib/page-title";
import { personActivityScope, personActivitySearch } from "./-person-activity-address";
import { PersonActivityContent } from "./-PersonActivity";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/people_/$personId")({
	validateSearch: personActivitySearch,
	beforeLoad: ({ context, params, search }) => {
		const scope =
			context.workspace && personActivityScope(context.workspace, params.personId, search);
		if (!scope) {
			throw notFound();
		}
		return { scope };
	},
	head: pageHead("Person activity"),
	component: PersonPage,
});

function PersonPage() {
	const { scope } = Route.useRouteContext();
	return (
		<PageLayout>
			<PageBack
				parent={{
					path: `/w/${encodeURIComponent(scope.workspaceSlug)}/work`,
					name: entryLabel("workspace-activity"),
				}}
			/>
			<PersonActivityContent scope={scope} level={2} />
		</PageLayout>
	);
}
