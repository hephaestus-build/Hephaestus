import { createFileRoute, notFound } from "@tanstack/react-router";
import { entryLabel } from "@/domain/navigation/navigation-labels";
import { WORK_ITEM_ID } from "@/modules/context/entities/items/work-item-id";
import { pageHead } from "@/modules/platform/navigation/shared/page-title";
import { itemSearch } from "./-detail-address";
import { WorkItem } from "./-WorkItem";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/work_/items/$itemId")({
	validateSearch: itemSearch,
	remountDeps: ({ params }) => params,
	loader: ({ params }) => {
		if (!WORK_ITEM_ID.test(params.itemId)) {
			throw notFound();
		}
	},
	head: pageHead(entryLabel("activity")),
	component: WorkItemRoute,
});

function WorkItemRoute() {
	return <WorkItem {...Route.useParams()} type={Route.useSearch().type} />;
}
